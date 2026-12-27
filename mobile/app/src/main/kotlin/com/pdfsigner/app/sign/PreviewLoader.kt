package com.pdfsigner.app.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pdfsigner.engine.Pipeline
import com.pdfsigner.engine.PreviewSession
import com.pdfsigner.engine.SignException
import com.pdfsigner.engine.SignLimits
import com.pdfsigner.engine.SignatureImage
import java.io.File
import java.util.concurrent.CancellationException

/** One rendered page plus normalized overlay rects. */
data class PreviewPageUi(
    val pageNumber: Int,
    val bitmap: Bitmap,
    val placeholderRects: List<NormalizedRect>,
    val imageRects: List<NormalizedRect>,
)

/** State of the M4 preview step. */
sealed interface PreviewState {
    data object Idle : PreviewState
    data object Loading : PreviewState
    data class Ready(
        val sourceName: String,
        val pages: List<PreviewPageUi>,
        val totalPages: Int,
        val placeholderCount: Int,
        val hiddenPlaceholderPages: Int,
    ) : PreviewState

    data class NoPlaceholder(val sourceName: String) : PreviewState
    data class Failed(val sourceName: String, val message: String) : PreviewState
}

/**
 * Analyzes the first picked PDF with the engine (same decision chain as
 * signing, no mutation) and renders up to [MAX_PREVIEW_PAGES] placeholder
 * pages with Android's [PdfRenderer]. Runs on a background dispatcher; never
 * throws for bad input — failures become [PreviewState.Failed] so signing
 * can still be attempted.
 *
 * Expensive work is cached across signer-name/signature edits: the PDF is
 * parsed once into a [PreviewSession] and the rendered page bitmaps are
 * reused, so subsequent edits only recompute name matching and placement.
 * Call [clearCache] when the selected PDF changes or the form resets.
 */
object PreviewLoader {

    const val MAX_PREVIEW_PAGES = 6
    private const val MAX_RENDER_DIM = 800
    private const val STALE_TEMP_MS = 60L * 60L * 1000L

    private val lock = Any()
    private var cacheGeneration = 0L
    private var cacheKey: String? = null
    private var cachedSession: PreviewSession? = null
    private val cachedBitmaps = HashMap<Int, Bitmap>()

    /** Drops the cached parsed session/bitmaps for the previously loaded PDF. */
    fun clearCache() {
        synchronized(lock) {
            cacheGeneration++
            cacheKey = null
            cachedSession = null
            cachedBitmaps.clear()
        }
    }

    fun load(
        context: Context,
        uri: Uri,
        sourceName: String,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits = SignLimits.DEFAULT,
        cancelled: () -> Boolean = { false },
    ): PreviewState = try {
        loadInner(context, uri, sourceName, signerName, signature, limits, cancelled)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SignException) {
        PreviewState.Failed(sourceName, InputRules.describeFailure(e))
    } catch (e: OutOfMemoryError) {
        PreviewState.Failed(sourceName, "Not enough memory to render the preview.")
    } catch (e: Throwable) {
        // Preview is optional: renderer errors must not crash the form.
        PreviewState.Failed(
            sourceName,
            "Could not render preview${e.message?.let { ": $it" } ?: "."}",
        )
    }

    private fun loadInner(
        context: Context,
        uri: Uri,
        sourceName: String,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits,
        cancelled: () -> Boolean,
    ): PreviewState {
        val key = uri.toString()
        val generation: Long
        var session: PreviewSession?
        synchronized(lock) {
            generation = cacheGeneration
            session = if (cacheKey == key) cachedSession else null
        }

        var tempPdf: File? = null
        try {
            if (session == null) {
                if (cancelled()) throw CancellationException("Preview cancelled")
                val dir = File(context.cacheDir, "preview").apply { mkdirs() }
                cleanupStale(dir)
                val file = File.createTempFile("preview_", ".pdf", dir)
                tempPdf = file
                DocumentIo.copyUriToFileCapped(context.contentResolver, uri, limits.maxInputBytes, file)
                if (cancelled()) throw CancellationException("Preview cancelled")
                val prepared = Pipeline.preparePreview(file, limits, cancelled)
                synchronized(lock) {
                    if (generation == cacheGeneration) {
                        if (cacheKey != key) {
                            cacheKey = key
                            cachedBitmaps.clear()
                        }
                        cachedSession = prepared
                    }
                }
                session = prepared
            }

            val active = session
            val resolved = active.resolve(signerName, signature, cancelled)
            if (resolved.pages.isEmpty()) {
                return PreviewState.NoPlaceholder(sourceName)
            }
            val toRender = resolved.pages.take(MAX_PREVIEW_PAGES)
            val cachedSnapshot = synchronized(lock) { HashMap(cachedBitmaps) }
            val missing = toRender.filter { cachedSnapshot[it.page] == null }
            val newlyRendered = HashMap<Int, Bitmap>()
            if (missing.isNotEmpty()) {
                if (cancelled()) throw CancellationException("Preview cancelled")
                var file = tempPdf
                if (file == null || !file.exists()) {
                    // Same PDF, but its cached bitmaps are incomplete/cleared:
                    // re-materialize the temp PDF only for the missing pages.
                    if (cancelled()) throw CancellationException("Preview cancelled")
                    val dir = File(context.cacheDir, "preview").apply { mkdirs() }
                    cleanupStale(dir)
                    file = File.createTempFile("preview_", ".pdf", dir)
                    tempPdf = file
                    DocumentIo.copyUriToFileCapped(
                        context.contentResolver, uri, limits.maxInputBytes, file,
                    )
                }
                try {
                    renderPages(file, missing, newlyRendered, cancelled)
                } catch (e: Throwable) {
                    newlyRendered.values.forEach { it.recycle() }
                    throw e
                }
                synchronized(lock) {
                    if (generation == cacheGeneration && cacheKey == key) {
                        cachedBitmaps.putAll(newlyRendered)
                    }
                }
            }

            val pages = toRender.map { preview ->
                val bitmap = cachedSnapshot[preview.page]
                    ?: newlyRendered[preview.page]
                    ?: error("missing rendered page ${preview.page}")
                val placeholders = preview.placeholders.map {
                    PreviewGeometry.normalize(
                        it.placeholderRect,
                        preview.pageSize.first, preview.pageSize.second, preview.rotation,
                    )
                }
                val images = preview.placeholders.map {
                    PreviewGeometry.normalize(
                        it.imageRect,
                        preview.pageSize.first, preview.pageSize.second, preview.rotation,
                    )
                }
                PreviewPageUi(
                    pageNumber = preview.page,
                    bitmap = bitmap,
                    placeholderRects = placeholders,
                    imageRects = images,
                )
            }

            return PreviewState.Ready(
                sourceName = sourceName,
                pages = pages,
                totalPages = resolved.totalPages,
                placeholderCount = resolved.pages.sumOf { it.placeholders.size },
                hiddenPlaceholderPages = resolved.pages.size - pages.size,
            )
        } finally {
            tempPdf?.delete()
        }
    }

    private fun renderPages(
        pdfFile: File,
        toRender: List<com.pdfsigner.engine.PagePreview>,
        out: MutableMap<Int, Bitmap>,
        cancelled: () -> Boolean,
    ) {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            for (preview in toRender) {
                if (cancelled()) throw CancellationException("Preview cancelled")
                val index = preview.page - 1
                if (index !in 0 until renderer.pageCount) continue
                val (renderW, renderH) = PreviewGeometry.renderSize(
                    preview.pageSize.first, preview.pageSize.second,
                    preview.rotation, MAX_RENDER_DIM,
                )
                val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                try {
                    val page = renderer.openPage(index)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } finally {
                        page.close()
                    }
                } catch (e: Throwable) {
                    bitmap.recycle()
                    throw e
                }
                out[preview.page] = bitmap
            }
        } finally {
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun cleanupStale(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_TEMP_MS
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) f.delete()
        }
    }
}
