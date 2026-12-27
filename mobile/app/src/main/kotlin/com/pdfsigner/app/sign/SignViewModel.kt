package com.pdfsigner.app.sign

import android.app.Application
import android.content.Intent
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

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

    val inputEnabled: Boolean get() = !signing && !writing
}

/**
 * M4 flow: pick one or more PDFs → signature → name → live preview →
 * batch sign with progress → save/share (single PDF or signed ZIP).
 *
 * Signing/preview/save/share all run on [Dispatchers.IO] with the engine's
 * input caps; per-file failures never abort the rest of a batch.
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

    init {
        restoreStoredSignature()
    }

    // ------------------------------------------------------------------ PDF

    /** Replaces the selection with [uris], keeping only validated PDFs. */
    fun onPdfsPicked(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.signing || _state.value.writing) return
        if (uris.size > InputRules.MAX_BATCH_FILES) {
            _state.update {
                it.copy(error = "You can sign up to ${InputRules.MAX_BATCH_FILES} PDFs at once.")
            }
            return
        }
        uris.forEach { uri ->
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        viewModelScope.launch {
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
                    } catch (e: SignException) {
                        bad += "$label: ${InputRules.describeFailure(e)}"
                    } catch (e: Exception) {
                        bad += "$label: Could not open that file."
                    }
                }
                valid to bad
            }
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
        }
    }

    fun removePdf(uri: Uri) {
        val snapshot = _state.value
        if (!snapshot.inputEnabled) return
        val remaining = snapshot.pdfs.filterNot { it.uri == uri }
        if (remaining.size == snapshot.pdfs.size) return
        clearOutputs()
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
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) {
                val bytes = signatureStore.load() ?: return@withContext null
                val result = SignatureLoader.load { ByteArrayInputStream(bytes) }
                if (result is SignatureLoader.Result.Ok) {
                    result
                } else {
                    signatureStore.clear()
                    null
                }
            }
            if (restored != null && _state.value.signature == null) {
                applySignatureResult(restored, stored = true)
            }
        }
    }

    fun onImagePicked(uri: Uri) {
        viewModelScope.launch {
            val (result, stored) = withContext(Dispatchers.IO) {
                loadSignatureSafely { resolver.openInputStream(uri) }
            }
            applySignatureResult(result, stored)
        }
    }

    /** Creates a private cache file + content URI for `TakePicture`. */
    fun createCaptureUri(): Uri? {
        val app = getApplication<Application>()
        return try {
            val dir = File(app.cacheDir, "captures").apply { mkdirs() }
            val file = File.createTempFile("signature_", ".jpg", dir)
            pendingCapture = file
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } catch (e: IOException) {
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
        viewModelScope.launch {
            val (result, stored) = withContext(Dispatchers.IO) {
                try {
                    loadSignatureSafely { FileInputStream(file) }
                } finally {
                    file.delete()
                }
            }
            applySignatureResult(result, stored)
        }
    }

    /**
     * Loads an image from [open] and, when it is small enough, persists the
     * original bytes encrypted so the signature returns on next launch.
     * Larger images still sign normally, they are just not stored.
     */
    private fun loadSignatureSafely(open: () -> InputStream?): Pair<SignatureLoader.Result, Boolean> = try {
        val bytes = readBytesUpTo(open, SignatureStore.MAX_BYTES)
        if (bytes == null) {
            SignatureLoader.load(open) to false
        } else {
            val result = SignatureLoader.load { ByteArrayInputStream(bytes) }
            val stored = result is SignatureLoader.Result.Ok && signatureStore.save(bytes)
            result to stored
        }
    } catch (e: OutOfMemoryError) {
        SignatureLoader.Result.Failed("Image is too large to process.") to false
    } catch (e: Exception) {
        SignatureLoader.Result.Failed("Could not read the image.") to false
    }

    /** Returns the stream bytes, or null when the stream is missing or over [maxBytes]. */
    private fun readBytesUpTo(open: () -> InputStream?, maxBytes: Long): ByteArray? {
        val input = open() ?: return null
        input.use { ins ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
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
                schedulePreview(debounceMs = 0)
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
        previewJob?.cancel()
        previewSeq++
        clearOutputs()
        viewModelScope.launch(Dispatchers.IO) { signatureStore.clear() }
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
        val capped = if (value.length > limits.maxSignerNameChars) {
            value.take(limits.maxSignerNameChars)
        } else {
            value
        }
        val snapshot = _state.value
        if (capped == snapshot.signerName) return
        if (snapshot.items.isNotEmpty()) clearOutputs()
        _state.update { it.copy(signerName = capped, items = emptyList(), shareRequest = null) }
        schedulePreview(debounceMs = 350)
    }

    // ---------------------------------------------------------------- preview

    /**
     * Re-runs preview analysis/render for the first selected PDF. Stale jobs
     * are cancelled and results from an older sequence number are dropped.
     */
    private fun schedulePreview(debounceMs: Long) {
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
        _state.update { it.copy(preview = PreviewState.Loading) }
        previewJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            val result = withContext(Dispatchers.IO) {
                PreviewLoader.load(
                    context = getApplication<Application>(),
                    uri = pdf.uri,
                    sourceName = pdf.name,
                    signerName = name,
                    signature = signature,
                    limits = limits,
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
        val pdfs = snapshot.pdfs
        val signature = snapshot.signature ?: return
        val name = snapshot.signerName.trim()
        if (snapshot.signing || snapshot.writing || pdfs.isEmpty() || name.isEmpty()) return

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
                            val bytes = DocumentIo.readBytesCapped(
                                resolver, pdf.uri, limits.maxInputBytes,
                            )
                            val result = Pipeline.processPdf(bytes, name, signature, limits)
                            val placeholderCount = result.pages.sumOf { it.decisions.size }
                            if (placeholderCount == 0) {
                                BatchItem(pdf, SignItemStatus.NO_PLACEHOLDER)
                            } else {
                                val uniqueName = InputRules.uniqueFileName(
                                    InputRules.signedFileName(pdf.name), usedNames,
                                )
                                val file = File(outDir, uniqueName)
                                FileOutputStream(file).use { it.write(result.outputPdf) }
                                BatchItem(
                                    source = pdf,
                                    status = SignItemStatus.SIGNED,
                                    signed = SignedOutput(
                                        file = file,
                                        fileName = uniqueName,
                                        sizeBytes = file.length(),
                                        placeholderCount = placeholderCount,
                                        signedPageCount = result.pages.size,
                                    ),
                                )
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
        val outputs = _state.value.signedOutputs
        if (outputs.isEmpty() || _state.value.writing) return
        if (!zip && outputs.size != 1) return
        val label = if (zip) InputRules.ZIP_FILE_NAME else outputs.single().fileName
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val out = resolver.openOutputStream(uri, "rwt")
                        ?: throw IOException("Could not open destination.")
                    out.use { stream ->
                        if (zip) {
                            ZipExporter.writeZip(
                                stream,
                                outputs.map { it.fileName to it.file },
                            )
                        } else {
                            outputs.single().file.inputStream().use { it.copyTo(stream) }
                        }
                    }
                }
            }.isSuccess
            _state.update {
                if (ok) {
                    it.copy(writing = false, toast = "Saved $label")
                } else {
                    it.copy(writing = false, error = "Could not save the file.")
                }
            }
        }
    }

    /**
     * Prepares a shareable cache URI: the PDF for one signed file, or
     * `signed_pdfs.zip` for a batch (mirrors server bulk download).
     */
    fun share() {
        val outputs = _state.value.signedOutputs
        if (outputs.isEmpty() || _state.value.writing) return
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val dir = File(app.cacheDir, "share").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    if (outputs.size == 1) {
                        val out = outputs.single()
                        val file = File(dir, out.fileName)
                        out.file.inputStream().use { ins ->
                            file.outputStream().use { o -> ins.copyTo(o) }
                        }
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
            }
            outcome.fold(
                onSuccess = { req ->
                    _state.update { it.copy(writing = false, shareRequest = req) }
                },
                onFailure = {
                    _state.update {
                        it.copy(writing = false, error = "Could not prepare the file to share.")
                    }
                },
            )
        }
    }

    fun onShareLaunched() = _state.update { it.copy(shareRequest = null) }
    fun onToastShown() = _state.update { it.copy(toast = null) }
    fun dismissError() = _state.update { it.copy(error = null) }
    fun reportError(message: String) = _state.update { it.copy(error = message) }

    /** Clears PDFs + results but keeps the signature and name for the next run. */
    fun reset() {
        previewJob?.cancel()
        previewSeq++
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
