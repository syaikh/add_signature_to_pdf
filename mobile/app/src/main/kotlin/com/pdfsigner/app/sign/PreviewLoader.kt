package com.pdfsigner.app.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pdfsigner.engine.Pipeline
import com.pdfsigner.engine.SignException
import com.pdfsigner.engine.SignLimits
import com.pdfsigner.engine.SignatureImage
import java.io.File
import java.io.FileOutputStream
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
 */
object PreviewLoader {

    const val MAX_PREVIEW_PAGES = 6
    private const val MAX_RENDER_DIM = 960

    fun load(
        context: Context,
        uri: Uri,
        sourceName: String,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits = SignLimits.DEFAULT,
    ): PreviewState = try {
        loadInner(context, uri, sourceName, signerName, signature, limits)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SignException) {
        PreviewState.Failed(sourceName, InputRules.describeFailure(e))
    } catch (e: Throwable) {
        // Preview is optional: OOM or renderer errors must not crash the form.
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
    ): PreviewState {
        val bytes = DocumentIo.readBytesCapped(
            context.contentResolver, uri, limits.maxInputBytes,
        )
        val analysis = Pipeline.analyzePdf(bytes, signerName, signature, limits)
        if (analysis.pages.isEmpty()) {
            return PreviewState.NoPlaceholder(sourceName)
        }
        val dir = File(context.cacheDir, "preview").apply { mkdirs() }
        // Unique per run: a cancelled job may still be inside PdfRenderer
        // while the next preview starts; sharing one file could delete it
        // out from under the new render.
        dir.listFiles()?.forEach { it.delete() }
        val pdfFile = File.createTempFile("preview_", ".pdf", dir)
        FileOutputStream(pdfFile).use { it.write(bytes) }

        val toRender = analysis.pages.take(MAX_PREVIEW_PAGES)
        val pages = mutableListOf<PreviewPageUi>()
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            for (preview in toRender) {
                val index = preview.page - 1
                if (index !in 0 until renderer.pageCount) continue
                val (renderW, renderH) = PreviewGeometry.renderSize(
                    preview.pageSize.first, preview.pageSize.second,
                    preview.rotation, MAX_RENDER_DIM,
                )
                val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                val page = renderer.openPage(index)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                } catch (e: Throwable) {
                    bitmap.recycle()
                    throw e
                } finally {
                    page.close()
                }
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
                pages += PreviewPageUi(
                    pageNumber = preview.page,
                    bitmap = bitmap,
                    placeholderRects = placeholders,
                    imageRects = images,
                )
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
            pdfFile.delete()
        }

        return PreviewState.Ready(
            sourceName = sourceName,
            pages = pages,
            totalPages = analysis.totalPages,
            placeholderCount = analysis.pages.sumOf { it.placeholders.size },
            hiddenPlaceholderPages = analysis.pages.size - pages.size,
        )
    }
}
