package com.pdfsigner.app.sign

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pdfsigner.engine.Pipeline
import com.pdfsigner.engine.SignException
import com.pdfsigner.engine.SignLimits
import com.pdfsigner.engine.SignatureImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

/** A PDF chosen through SAF, shown in the form. */
data class PickedPdf(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long?,
)

/** One signed PDF stored in the app cache (kept off the heap for batches). */
class SignedOutput(
    val file: File,
    val fileName: String,
    val sizeBytes: Long,
    val placeholderCount: Int,
    val signedPageCount: Int,
)

enum class SignItemStatus { PENDING, SIGNING, SIGNED, NO_PLACEHOLDER, FAILED }

/** Per-file state in the batch progress/result list. */
data class BatchItem(
    val source: PickedPdf,
    val status: SignItemStatus = SignItemStatus.PENDING,
    val reason: String? = null,
    val signed: SignedOutput? = null,
)

data class BatchProgress(
    val total: Int,
    val completed: Int,
    val currentName: String?,
)

/** One-shot share request (single PDF or batch ZIP) handled by the UI. */
data class ShareRequest(
    val uris: List<Uri>,
    val mimeType: String,
    val title: String,
)

/** Everything the M4 screen renders. */
data class SignUiState(
    val pdfs: List<PickedPdf> = emptyList(),
    val signature: SignatureImage? = null,
    val signaturePreview: Bitmap? = null,
    /** True when the current signature is stored encrypted for next launch. */
    val signatureStored: Boolean = false,
    val signerName: String = "",
    val preview: PreviewState = PreviewState.Idle,
    val loadingPdfs: Boolean = false,
    val loadingSignature: Boolean = false,
    val signing: Boolean = false,
    val progress: BatchProgress? = null,
    val items: List<BatchItem> = emptyList(),
    val writing: Boolean = false,
    val error: String? = null,
    val toast: String? = null,
    val shareRequest: ShareRequest? = null,
) {
    val signedOutputs: List<SignedOutput>
        get() = items.mapNotNull { if (it.status == SignItemStatus.SIGNED) it.signed else null }

    val inputEnabled: Boolean
        get() = !signing && !writing && !loadingPdfs && !loadingSignature
}

/**
 * M4 flow: pick one or more PDFs → signature → name → live preview →
 * batch sign with progress → save/share (single PDF or signed ZIP).
 *
 * Signing/preview/save/share all run off the main thread with the engine's
 * input caps; per-file failures never abort the rest of a batch. Async
 * pick/load operations are guarded by sequence numbers and a single worker
 * for previews and signature-store writes so stale results cannot overwrite
 * newer state or clear outputs mid-signing.
 */
class SignViewModel(application: Application) : AndroidViewModel(application) {

    private val limits = SignLimits.DEFAULT
    private val resolver get() = getApplication<Application>().contentResolver
    private val signatureStore = SignatureStore(application)

    private val _state = MutableStateFlow(SignUiState())
    val state: StateFlow<SignUiState> = _state.asStateFlow()

    private var pendingCapture: File? = null
    private var previewJob: Job? = null
    private var previewSeq = 0L
    private var pdfPickJob: Job? = null
    private var pdfPickSeq = 0L
    private var signatureLoadJob: Job? = null
    private var restoreJob: Job? = null
    private var signatureSeq = 0L

    // Serialize blocking preview work and signature-store writes. Preview
    // cancellation checks happen inside the engine loop; store operations
    // must execute in call order (clear then save, etc.).
    private val previewDispatcher =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "pdfsigner-preview").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    private val storeDispatcher =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "pdfsigner-signature-store").apply { isDaemon = true }
        }.asCoroutineDispatcher()

    init {
        cleanupStaleCache()
        restoreStoredSignature()
    }

    override fun onCleared() {
        previewJob?.cancel()
        signatureLoadJob?.cancel()
        pdfPickJob?.cancel()
        restoreJob?.cancel()
        PreviewLoader.clearCache()
        previewDispatcher.close()
        storeDispatcher.close()
        super.onCleared()
    }

    private fun cleanupStaleCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
            val cache = getApplication<Application>().cacheDir
            for (name in listOf("captures", "work", "outputs", "preview")) {
                File(cache, name).listFiles()?.forEach { f ->
                    if (f.isFile && f.lastModified() < cutoff) f.delete()
                }
            }
        }
    }

    // ------------------------------------------------------------------ PDF

    /** Replaces the selection with [uris], keeping only validated PDFs. */
    fun onPdfsPicked(uris: List<Uri>) {
        if (uris.isEmpty() || !_state.value.inputEnabled) return
        if (uris.size > InputRules.MAX_BATCH_FILES) {
            _state.update {
                it.copy(error = "You can sign up to ${InputRules.MAX_BATCH_FILES} PDFs at once.")
            }
            return
        }
        pdfPickJob?.cancel()
        val seq = ++pdfPickSeq
        _state.update { it.copy(loadingPdfs = true, error = null) }
        pdfPickJob = viewModelScope.launch {
            try {
                val (accepted, rejected) = withContext(Dispatchers.IO) {
                    val valid = mutableListOf<PickedPdf>()
                    val bad = mutableListOf<String>()
                    for (uri in uris) {
                        var label = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
                        try {
                            val meta = readMeta(uri)
                            label = meta.name
                            val size = meta.sizeBytes
                            if (size != null && size > limits.maxInputBytes) {
                                throw SignException.TooLarge(size, limits.maxInputBytes)
                            }
                            if (!DocumentIo.hasPdfHeader(resolver, uri)) throw SignException.NotAPdf()
                            valid += meta
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: SignException) {
                            bad += "$label: ${InputRules.describeFailure(e)}"
                        } catch (e: Exception) {
                            bad += "$label: Could not open that file."
                        }
                    }
                    valid to bad
                }
                if (seq != pdfPickSeq) return@launch
                val errorMsg = when {
                    rejected.isEmpty() -> null
                    accepted.isEmpty() -> rejected.joinToString("\n")
                    else -> "Skipped — " + rejected.joinToString("; ")
                }
                if (accepted.isEmpty()) {
                    _state.update { it.copy(error = errorMsg ?: "No PDFs selected.") }
                    return@launch
                }
                clearOutputs()
                PreviewLoader.clearCache()
                _state.update { prev ->
                    prev.copy(
                        pdfs = accepted,
                        items = emptyList(),
                        progress = null,
                        error = errorMsg,
                        toast = null,
                        shareRequest = null,
                    )
                }
                schedulePreview(debounceMs = 0)
            } finally {
                if (seq == pdfPickSeq) {
                    _state.update { it.copy(loadingPdfs = false) }
                }
            }
        }
    }

    fun removePdf(uri: Uri) {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        val remaining = snapshot.pdfs.filterNot { it.uri == uri }
        if (remaining.size == snapshot.pdfs.size) return
        clearOutputs()
        PreviewLoader.clearCache()
        _state.update {
            it.copy(
                pdfs = remaining,
                items = emptyList(),
                progress = null,
                toast = null,
                shareRequest = null,
            )
        }
        schedulePreview(debounceMs = 0)
    }

    private fun readMeta(uri: Uri): PickedPdf {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        }
        val fallback = uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
        return PickedPdf(uri, name?.takeIf { it.isNotBlank() } ?: fallback, size)
    }

    // ------------------------------------------------------------ signature

    /** Restores the encrypted saved signature (if any) on cold start. */
    private fun restoreStoredSignature() {
        val seq = ++signatureSeq
        restoreJob = viewModelScope.launch {
            val restored = withContext(storeDispatcher) {
                val bytes = signatureStore.load() ?: return@withContext null
                val result = SignatureLoader.load { ByteArrayInputStream(bytes) }
                if (result is SignatureLoader.Result.Ok) {
                    result
                } else {
                    signatureStore.clear()
                    null
                }
            }
            if (restored != null &&
                seq == signatureSeq &&
                _state.value.signature == null
            ) {
                // Do not require inputEnabled here: a restore that finishes
                // while PDFs are being validated should still apply.
                applySignatureResult(restored, stored = true)
            }
        }
    }

    fun onImagePicked(uri: Uri) {
        loadSignature(open = { resolver.openInputStream(uri) })
    }

    /** Creates a private cache file + content URI for `TakePicture`. */
    fun createCaptureUri(): Uri? {
        if (!_state.value.inputEnabled) return null
        val app = getApplication<Application>()
        pendingCapture?.delete()
        pendingCapture = null
        return try {
            val dir = File(app.cacheDir, "captures").apply { mkdirs() }
            val file = File.createTempFile("signature_", ".jpg", dir)
            pendingCapture = file
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } catch (e: Exception) {
            pendingCapture?.delete()
            pendingCapture = null
            _state.update { it.copy(error = "Could not start the camera.") }
            null
        }
    }

    fun onCameraResult(success: Boolean) {
        val file = pendingCapture
        pendingCapture = null
        if (!success || file == null) {
            file?.delete()
            return
        }
        loadSignature(
            open = { FileInputStream(file) },
            cleanup = { file.delete() },
        )
    }

    /** Called by the UI when no camera activity could be launched. */
    fun onCameraUnavailable() {
        pendingCapture?.delete()
        pendingCapture = null
        _state.update { it.copy(error = "No camera app available on this device.") }
    }

    private class DecodedSignature(
        val result: SignatureLoader.Result,
        val encodable: ByteArray?,
    )

    private fun decodeSignature(open: () -> InputStream?): DecodedSignature = try {
        when (val result = SignatureLoader.load(open)) {
            is SignatureLoader.Result.Ok -> DecodedSignature(
                result,
                SignatureLoader.encodeForStorage(result.signature),
            )
            is SignatureLoader.Result.Failed -> DecodedSignature(result, null)
        }
    } catch (e: OutOfMemoryError) {
        DecodedSignature(SignatureLoader.Result.Failed("Image is too large to process."), null)
    } catch (e: Exception) {
        DecodedSignature(SignatureLoader.Result.Failed("Could not read the image."), null)
    }

    private fun loadSignature(open: () -> InputStream?, cleanup: () -> Unit = {}) {
        if (!_state.value.inputEnabled) {
            cleanup()
            return
        }
        restoreJob?.cancel()
        signatureLoadJob?.cancel()
        val seq = ++signatureSeq
        _state.update { it.copy(loadingSignature = true, error = null) }
        signatureLoadJob = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    try {
                        decodeSignature(open)
                    } finally {
                        cleanup()
                    }
                }
                if (seq != signatureSeq) return@launch
                val stored = if (loaded.encodable != null &&
                    loaded.result is SignatureLoader.Result.Ok
                ) {
                    withContext(storeDispatcher) {
                        signatureStore.save(loaded.encodable)
                    }
                } else {
                    false
                }
                if (seq != signatureSeq) return@launch
                applySignatureResult(loaded.result, stored)
            } finally {
                if (seq == signatureSeq) {
                    _state.update { it.copy(loadingSignature = false) }
                }
            }
        }
    }

    private fun applySignatureResult(result: SignatureLoader.Result, stored: Boolean = false) {
        when (result) {
            is SignatureLoader.Result.Ok -> {
                clearOutputs()
                _state.update {
                    it.copy(
                        signature = result.signature,
                        signaturePreview = result.preview,
                        signatureStored = stored,
                        items = emptyList(),
                        shareRequest = null,
                        error = null,
                    )
                }
                schedulePreview(debounceMs = 0, showLoading = false)
            }
            is SignatureLoader.Result.Failed -> _state.update {
                it.copy(error = result.message)
            }
        }
    }

    /** Clears the current signature and deletes the encrypted saved copy. */
    fun clearSignature() {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        signatureSeq++
        restoreJob?.cancel()
        signatureLoadJob?.cancel()
        previewJob?.cancel()
        previewSeq++
        clearOutputs()
        viewModelScope.launch(storeDispatcher) { signatureStore.clear() }
        _state.update {
            it.copy(
                signature = null,
                signaturePreview = null,
                signatureStored = false,
                preview = PreviewState.Idle,
                items = emptyList(),
                progress = null,
                toast = null,
                shareRequest = null,
            )
        }
    }

    // ----------------------------------------------------------- signer name

    fun onNameChange(value: String) {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        val capped = if (value.length > limits.maxSignerNameChars) {
            value.take(limits.maxSignerNameChars)
        } else {
            value
        }
        if (capped == snapshot.signerName) return
        if (snapshot.items.isNotEmpty()) clearOutputs()
        _state.update { it.copy(signerName = capped, items = emptyList(), shareRequest = null) }
        // Keep the current preview visible while the debounced recompute runs:
        // swapping Ready <-> Loading on every keystroke resizes the scroll
        // content and makes the screen bounce with the keyboard open.
        schedulePreview(debounceMs = 350, showLoading = false)
    }

    // ---------------------------------------------------------------- preview

    /**
     * Re-runs preview analysis/render for the first selected PDF. Stale jobs
     * are cancelled, preview work is serialized on [previewDispatcher], and
     * results from an older sequence number are dropped. The loader caches
     * the parsed session and rendered bitmaps for the current PDF.
     */
    private fun schedulePreview(debounceMs: Long, showLoading: Boolean = true) {
        previewJob?.cancel()
        val snapshot = _state.value
        val pdf = snapshot.pdfs.firstOrNull()
        val signature = snapshot.signature
        val name = snapshot.signerName.trim()
        if (pdf == null || signature == null || name.isEmpty()) {
            previewSeq++
            _state.update { it.copy(preview = PreviewState.Idle) }
            return
        }
        val seq = ++previewSeq
        // showLoading=false is used for text/signature edits on the same PDF:
        // keep the existing preview (stale-while-revalidate) so its height
        // stays stable instead of collapsing to the tiny Loading row and
        // bouncing the form under the keyboard on every character.
        if (showLoading || snapshot.preview is PreviewState.Idle) {
            _state.update { it.copy(preview = PreviewState.Loading) }
        }
        previewJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            val thisJob = coroutineContext[Job]
            val result = withContext(previewDispatcher) {
                PreviewLoader.load(
                    context = getApplication<Application>(),
                    uri = pdf.uri,
                    sourceName = pdf.name,
                    signerName = name,
                    signature = signature,
                    limits = limits,
                    cancelled = { thisJob?.isActive != true },
                )
            }
            if (seq == previewSeq) {
                _state.update { it.copy(preview = result) }
            }
        }
    }

    // ----------------------------------------------------------------- sign

    fun sign() {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        val pdfs = snapshot.pdfs
        val signature = snapshot.signature ?: return
        val name = snapshot.signerName.trim()
        if (pdfs.isEmpty() || name.isEmpty()) return

        previewJob?.cancel()
        previewSeq++
        clearOutputs()
        val initialItems = pdfs.map { BatchItem(it) }
        _state.update {
            it.copy(
                signing = true,
                error = null,
                toast = null,
                shareRequest = null,
                items = initialItems,
                progress = BatchProgress(pdfs.size, 0, pdfs.first().name),
            )
        }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val outDir = File(app.cacheDir, "outputs").apply { mkdirs() }
            val workDir = File(app.cacheDir, "work").apply { mkdirs() }
            val usedNames = mutableSetOf<String>()
            var completed = 0
            try {
                for ((index, pdf) in pdfs.withIndex()) {
                    _state.update { prev ->
                        val list = prev.items.toMutableList()
                        if (index < list.size) {
                            list[index] = list[index].copy(status = SignItemStatus.SIGNING)
                        }
                        prev.copy(
                            items = list,
                            progress = BatchProgress(pdfs.size, completed, pdf.name),
                        )
                    }
                    val outcome: BatchItem = try {
                        withContext(Dispatchers.IO) {
                            val stamp = System.nanoTime()
                            val workIn = File(workDir, "in_$stamp.pdf")
                            val tempOut = File(outDir, ".tmp_$stamp.pdf")
                            try {
                                DocumentIo.copyUriToFileCapped(
                                    resolver, pdf.uri, limits.maxInputBytes, workIn,
                                )
                                val result = Pipeline.processPdfToFile(
                                    workIn, tempOut, name, signature, limits,
                                )
                                if (result.placeholderCount == 0) {
                                    BatchItem(pdf, SignItemStatus.NO_PLACEHOLDER)
                                } else {
                                    val uniqueName = InputRules.uniqueFileName(
                                        InputRules.signedFileName(pdf.name), usedNames,
                                    )
                                    val file = File(outDir, uniqueName)
                                    if (!tempOut.renameTo(file)) {
                                        tempOut.copyTo(file, overwrite = true)
                                        tempOut.delete()
                                    }
                                    BatchItem(
                                        source = pdf,
                                        status = SignItemStatus.SIGNED,
                                        signed = SignedOutput(
                                            file = file,
                                            fileName = uniqueName,
                                            sizeBytes = file.length(),
                                            placeholderCount = result.placeholderCount,
                                            signedPageCount = result.signedPageCount,
                                        ),
                                    )
                                }
                            } finally {
                                workIn.delete()
                                tempOut.delete()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: OutOfMemoryError) {
                        BatchItem(
                            pdf,
                            SignItemStatus.FAILED,
                            reason = "Not enough memory to process this file.",
                        )
                    } catch (e: Exception) {
                        BatchItem(
                            pdf,
                            SignItemStatus.FAILED,
                            reason = InputRules.describeFailure(e),
                        )
                    }
                    completed++
                    _state.update { prev ->
                        val list = prev.items.toMutableList()
                        if (index < list.size) list[index] = outcome
                        prev.copy(
                            items = list,
                            progress = BatchProgress(
                                pdfs.size, completed, pdfs.getOrNull(completed)?.name,
                            ),
                        )
                    }
                }
            } finally {
                _state.update { it.copy(signing = false, progress = null) }
            }
        }
    }

    // ----------------------------------------------------------- save/share

    /** Writes the single signed PDF, or all signed PDFs as a ZIP when [zip]. */
    fun saveTo(uri: Uri, zip: Boolean) {
        val snapshot = _state.value
        val outputs = snapshot.signedOutputs
        if (outputs.isEmpty() || !snapshot.inputEnabled) return
        if (!zip && outputs.size != 1) return
        val label = if (zip) InputRules.ZIP_FILE_NAME else outputs.single().fileName
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val out = openDestination(uri)
                    out.use { stream ->
                        if (zip) {
                            ZipExporter.writeZip(
                                stream,
                                outputs.map { it.fileName to it.file },
                            )
                        } else {
                            copyFile(outputs.single().file, stream)
                        }
                    }
                }
                _state.update { it.copy(writing = false, toast = "Saved $label") }
            } catch (e: CancellationException) {
                _state.update { it.copy(writing = false) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(writing = false, error = "Could not save the file.") }
            }
        }
    }

    private fun openDestination(uri: Uri): OutputStream {
        val truncate = try {
            resolver.openOutputStream(uri, "rwt")
        } catch (e: Exception) {
            null
        }
        if (truncate != null) return truncate
        val fallback = try {
            resolver.openOutputStream(uri, "wt")
        } catch (e: Exception) {
            null
        }
        if (fallback != null) return fallback
        return resolver.openOutputStream(uri) ?: throw IOException("Could not open destination.")
    }

    private fun copyFile(file: File, out: OutputStream) {
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n > 0) out.write(buf, 0, n)
            }
        }
    }

    /**
     * Prepares a shareable cache URI: the PDF for one signed file, or
     * `signed_pdfs.zip` for a batch (mirrors server bulk download). Each
     * share gets its own subfolder so overwriting does not break a receiver
     * still reading the previous share's URI; folders older than an hour are
     * cleaned up.
     */
    fun share() {
        val snapshot = _state.value
        val outputs = snapshot.signedOutputs
        if (outputs.isEmpty() || !snapshot.inputEnabled) return
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            try {
                val req = withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val root = File(app.cacheDir, "share").apply { mkdirs() }
                    if (!root.isDirectory) throw IOException("Could not create share folder.")
                    val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
                    root.listFiles()?.forEach { f ->
                        if (f.lastModified() < cutoff) f.deleteRecursively()
                    }
                    val dir = newShareDir(root)
                    if (outputs.size == 1) {
                        val out = outputs.single()
                        val file = File(dir, out.fileName)
                        file.outputStream().use { o -> copyFile(out.file, o) }
                        val uri = FileProvider.getUriForFile(
                            app, "${app.packageName}.fileprovider", file,
                        )
                        ShareRequest(listOf(uri), "application/pdf", "Share signed PDF")
                    } else {
                        val file = File(dir, InputRules.ZIP_FILE_NAME)
                        file.outputStream().use { stream ->
                            ZipExporter.writeZip(
                                stream,
                                outputs.map { it.fileName to it.file },
                            )
                        }
                        val uri = FileProvider.getUriForFile(
                            app, "${app.packageName}.fileprovider", file,
                        )
                        ShareRequest(listOf(uri), "application/zip", "Share signed ZIP")
                    }
                }
                _state.update { it.copy(writing = false, shareRequest = req) }
            } catch (e: CancellationException) {
                _state.update { it.copy(writing = false) }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(writing = false, error = "Could not prepare the file to share.")
                }
            }
        }
    }

    private fun newShareDir(root: File): File {
        val stamp = System.currentTimeMillis()
        var i = 0
        while (i < 1000) {
            val dir = File(root, if (i == 0) "share_$stamp" else "share_${stamp}_$i")
            if (!dir.exists() && dir.mkdirs()) return dir
            i++
        }
        throw IOException("Could not create share folder.")
    }

    fun onShareLaunched() = _state.update { it.copy(shareRequest = null) }
    fun onToastShown() = _state.update { it.copy(toast = null) }
    fun dismissError() = _state.update { it.copy(error = null) }
    fun reportError(message: String) = _state.update { it.copy(error = message) }

    /** Clears PDFs + results but keeps the signature and name for the next run. */
    fun reset() {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        previewJob?.cancel()
        previewSeq++
        PreviewLoader.clearCache()
        clearOutputs()
        _state.update {
            it.copy(
                pdfs = emptyList(),
                preview = PreviewState.Idle,
                signing = false,
                progress = null,
                items = emptyList(),
                writing = false,
                error = null,
                toast = null,
                shareRequest = null,
            )
        }
    }

    private fun clearOutputs() {
        File(getApplication<Application>().cacheDir, "outputs")
            .listFiles()?.forEach { it.delete() }
    }
}
