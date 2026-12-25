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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** A PDF chosen through SAF, shown in the form. */
data class PickedPdf(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long?,
)

/** Result bytes + summary of one successful signing run. */
class SignedOutput(
    val outputPdf: ByteArray,
    val fileName: String,
    val placeholderCount: Int,
    val signedPageCount: Int,
)

/** Everything the M3 screen renders. */
data class SignUiState(
    val pdf: PickedPdf? = null,
    val signature: SignatureImage? = null,
    val signaturePreview: Bitmap? = null,
    val signerName: String = "",
    val signing: Boolean = false,
    val writing: Boolean = false,
    val error: String? = null,
    val toast: String? = null,
    val signed: SignedOutput? = null,
    val shareUri: Uri? = null,
)

/**
 * M3 single-file flow: pick → signature → name → sign → save/share.
 *
 * Signing runs on [Dispatchers.IO] (S1) with the engine's input caps (S2);
 * every failure surfaces as [SignUiState.error] via [InputRules.describeFailure].
 */
class SignViewModel(application: Application) : AndroidViewModel(application) {

    private val limits = SignLimits.DEFAULT
    private val resolver get() = getApplication<Application>().contentResolver

    private val _state = MutableStateFlow(SignUiState())
    val state: StateFlow<SignUiState> = _state.asStateFlow()

    private var pendingCapture: File? = null

    // ------------------------------------------------------------------ PDF

    fun onPdfPicked(uri: Uri) {
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val meta = readMeta(uri)
                    val size = meta.sizeBytes
                    if (size != null && size > limits.maxInputBytes) {
                        throw SignException.TooLarge(size, limits.maxInputBytes)
                    }
                    // Cheap header check before the user fills the whole form.
                    val headerOk = resolver.openInputStream(uri)?.use { ins ->
                        val head = ByteArray(5)
                        val n = ins.read(head)
                        n == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
                    } ?: false
                    if (!headerOk) throw SignException.NotAPdf()
                    meta
                }
            }
            outcome.fold(
                onSuccess = { meta ->
                    _state.update { it.copy(pdf = meta, signed = null, error = null) }
                },
                onFailure = { e ->
                    val msg = when (e) {
                        is SignException -> InputRules.describeFailure(e)
                        else -> "Could not open that file."
                    }
                    _state.update { it.copy(error = msg) }
                },
            )
        }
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

    fun onImagePicked(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                SignatureLoader.load { resolver.openInputStream(uri) }
            }
            applySignatureResult(result)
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
            val result = withContext(Dispatchers.IO) {
                SignatureLoader.load { FileInputStream(file) }.also { file.delete() }
            }
            applySignatureResult(result)
        }
    }

    private fun applySignatureResult(result: SignatureLoader.Result) {
        when (result) {
            is SignatureLoader.Result.Ok -> _state.update {
                it.copy(
                    signature = result.signature,
                    signaturePreview = result.preview,
                    signed = null,
                    error = null,
                )
            }
            is SignatureLoader.Result.Failed -> _state.update {
                it.copy(error = result.message)
            }
        }
    }

    // ----------------------------------------------------------- signer name

    fun onNameChange(value: String) {
        val capped = if (value.length > limits.maxSignerNameChars) {
            value.take(limits.maxSignerNameChars)
        } else {
            value
        }
        _state.update { it.copy(signerName = capped, signed = null) }
    }

    // ----------------------------------------------------------------- sign

    fun sign() {
        val snapshot = _state.value
        val pdf = snapshot.pdf ?: return
        val signature = snapshot.signature ?: return
        val name = snapshot.signerName.trim()
        if (snapshot.signing || snapshot.writing || name.isEmpty()) return

        _state.update { it.copy(signing = true, error = null, signed = null, toast = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = readBytesCapped(pdf.uri, limits.maxInputBytes)
                    Pipeline.processPdf(bytes, name, signature, limits)
                }
            }
            outcome.fold(
                onSuccess = { r ->
                    val out = SignedOutput(
                        outputPdf = r.outputPdf,
                        fileName = InputRules.signedFileName(pdf.name),
                        placeholderCount = r.pages.sumOf { it.decisions.size },
                        signedPageCount = r.pages.size,
                    )
                    _state.update { it.copy(signing = false, signed = out) }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(signing = false, error = InputRules.describeFailure(e))
                    }
                },
            )
        }
    }

    /** Streams the picked PDF with a hard cap (avoids reading huge files whole). */
    private fun readBytesCapped(uri: Uri, maxBytes: Long): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open the PDF.")
        input.use { ins ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) throw SignException.TooLarge(total, maxBytes)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    // ----------------------------------------------------------- save/share

    /** Writes the signed PDF to a SAF destination chosen by the user. */
    fun saveTo(uri: Uri) {
        val signed = _state.value.signed ?: return
        if (_state.value.writing) return
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val out = resolver.openOutputStream(uri, "rwt")
                        ?: throw IOException("Could not open destination.")
                    out.use { it.write(signed.outputPdf) }
                }
            }.isSuccess
            _state.update {
                if (ok) {
                    it.copy(writing = false, toast = "Saved ${signed.fileName}")
                } else {
                    it.copy(writing = false, error = "Could not save the file.")
                }
            }
        }
    }

    /** Copies the signed PDF to cache and exposes a shareable content URI. */
    fun share() {
        val signed = _state.value.signed ?: return
        if (_state.value.writing) return
        _state.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val dir = File(app.cacheDir, "share").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, signed.fileName)
                    file.writeBytes(signed.outputPdf)
                    FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                }
            }
            outcome.fold(
                onSuccess = { uri ->
                    _state.update { it.copy(writing = false, shareUri = uri) }
                },
                onFailure = {
                    _state.update {
                        it.copy(writing = false, error = "Could not prepare the file to share.")
                    }
                },
            )
        }
    }

    fun onShareLaunched() = _state.update { it.copy(shareUri = null) }
    fun onToastShown() = _state.update { it.copy(toast = null) }
    fun dismissError() = _state.update { it.copy(error = null) }

    /** Clears the PDF + result but keeps signature + name for the next file. */
    fun reset() = _state.update {
        it.copy(
            pdf = null,
            signed = null,
            signing = false,
            writing = false,
            error = null,
            toast = null,
            shareUri = null,
        )
    }
}
