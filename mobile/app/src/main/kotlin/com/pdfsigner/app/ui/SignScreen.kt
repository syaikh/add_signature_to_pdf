package com.pdfsigner.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pdfsigner.app.sign.BatchItem
import com.pdfsigner.app.sign.InputRules
import com.pdfsigner.app.sign.SignItemStatus
import com.pdfsigner.app.sign.SignUiState
import com.pdfsigner.app.sign.SignViewModel
import com.pdfsigner.engine.PLACEHOLDER
import com.pdfsigner.engine.SignLimits

/**
 * Stateful entry point: wires SAF (multi-select), gallery, camera, save
 * (PDF + ZIP) launchers and one-shot effects (share chooser, snackbar).
 */
@Composable
fun SignRoute(viewModel: SignViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) viewModel.onPdfsPicked(uris) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) viewModel.onImagePicked(uri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok -> viewModel.onCameraResult(ok) }

    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri -> if (uri != null) viewModel.saveTo(uri, zip = false) }

    val saveZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) viewModel.saveTo(uri, zip = true) }

    LaunchedEffect(state.toast) {
        val msg = state.toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.onToastShown()
    }

    LaunchedEffect(state.shareRequest) {
        val req = state.shareRequest ?: return@LaunchedEffect
        val clip = ClipData.newRawUri(null, req.uris.first())
        for (i in 1 until req.uris.size) clip.addItem(ClipData.Item(req.uris[i]))
        val send = if (req.uris.size > 1) {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = req.mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(req.uris))
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = req.mimeType
                putExtra(Intent.EXTRA_STREAM, req.uris.first())
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            context.startActivity(Intent.createChooser(send, req.title))
        } catch (e: ActivityNotFoundException) {
            viewModel.reportError("No app available to share this file.")
        } finally {
            viewModel.onShareLaunched()
        }
    }

    SignScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onPickPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
        onRemovePdf = viewModel::removePdf,
        onPickImage = {
            imagePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onTakePhoto = {
            val captureUri = viewModel.createCaptureUri()
            if (captureUri != null) {
                try {
                    cameraLauncher.launch(captureUri)
                } catch (e: ActivityNotFoundException) {
                    viewModel.onCameraUnavailable()
                } catch (e: SecurityException) {
                    viewModel.onCameraUnavailable()
                }
            }
        },
        onClearSignature = viewModel::clearSignature,
        onNameChange = viewModel::onNameChange,
        onSign = viewModel::sign,
        onSave = {
            val outputs = state.signedOutputs
            when {
                outputs.size == 1 -> savePdfLauncher.launch(outputs.single().fileName)
                outputs.size > 1 -> saveZipLauncher.launch(InputRules.ZIP_FILE_NAME)
            }
        },
        onShare = viewModel::share,
        onReset = viewModel::reset,
        onDismissError = viewModel::dismissError,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignScreen(
    state: SignUiState,
    snackbarHostState: SnackbarHostState,
    onPickPdf: () -> Unit,
    onRemovePdf: (Uri) -> Unit,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onClearSignature: () -> Unit,
    onNameChange: (String) -> Unit,
    onSign: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onReset: () -> Unit,
    onDismissError: () -> Unit,
) {
    val inputEnabled = state.inputEnabled
    val canSign = inputEnabled &&
        state.pdfs.isNotEmpty() &&
        state.signature != null &&
        state.signerName.isNotBlank()
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    if (showLicenses) {
        LicensesDialog(onDismiss = { showLicenses = false })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PDF Signer", fontWeight = FontWeight.SemiBold) },
                actions = {
                    TextButton(onClick = { showLicenses = true }) { Text("Licenses") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Sign $PLACEHOLDER placeholders offline — pick one or more PDFs. Nothing leaves your device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.error?.let { message ->
                ErrorBanner(message, onDismissError)
            }

            StepCard(step = 1, title = "PDF documents") {
                PdfSection(
                    state = state,
                    inputEnabled = inputEnabled,
                    onPickPdf = onPickPdf,
                    onRemovePdf = onRemovePdf,
                )
            }

            StepCard(step = 2, title = "Signature") {
                SignatureSection(
                    state = state,
                    inputEnabled = inputEnabled,
                    onPickImage = onPickImage,
                    onTakePhoto = onTakePhoto,
                    onClearSignature = onClearSignature,
                )
            }

            StepCard(step = 3, title = "Signer name") {
                OutlinedTextField(
                    value = state.signerName,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = inputEnabled,
                    singleLine = true,
                    label = { Text("Signer name") },
                    placeholder = { Text("e.g. Budi Santoso") },
                    supportingText = {
                        val limit = SignLimits.DEFAULT.maxSignerNameChars
                        val len = state.signerName.length
                        Text(
                            if (len >= limit - 20) {
                                "$len / $limit"
                            } else {
                                "Used to locate the name printed in the PDF."
                            },
                        )
                    },
                )
            }

            StepCard(step = 4, title = "Preview") {
                PreviewSection(
                    state = state.preview,
                    signaturePreview = state.signaturePreview,
                    pdfCount = state.pdfs.size,
                )
            }

            Button(
                onClick = onSign,
                enabled = canSign,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                if (state.signing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("Signing…")
                } else {
                    Text(
                        if (state.pdfs.size > 1) {
                            "Sign ${state.pdfs.size} PDFs"
                        } else {
                            "Sign PDF"
                        },
                    )
                }
            }

            if (state.signing || state.items.isNotEmpty()) {
                BatchSection(
                    state = state,
                    onSave = onSave,
                    onShare = onShare,
                    onReset = onReset,
                )
            }

            Text(
                "The app has no internet permission. PDFs and signatures stay on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun StepCard(
    step: Int,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$step",
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
        }
    }
}

@Composable
private fun PdfSection(
    state: SignUiState,
    inputEnabled: Boolean,
    onPickPdf: () -> Unit,
    onRemovePdf: (Uri) -> Unit,
) {
    if (state.pdfs.isEmpty()) {
        Button(onClick = onPickPdf, enabled = inputEnabled) { Text("Choose PDFs") }
        Text(
            "Pick one or more PDFs containing the $PLACEHOLDER placeholder (up to ${InputRules.MAX_BATCH_FILES} at once).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            state.pdfs.forEach { pdf ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            pdf.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            pdf.sizeBytes?.let { InputRules.formatFileSize(it) } ?: "PDF document",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { onRemovePdf(pdf.uri) },
                        enabled = inputEnabled,
                    ) { Text("Remove") }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onPickPdf, enabled = inputEnabled) {
                Text(if (state.pdfs.size == 1) "Change PDF" else "Change PDFs")
            }
            Text(
                if (state.pdfs.size == 1) "1 PDF selected" else "${state.pdfs.size} PDFs selected",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SignatureSection(
    state: SignUiState,
    inputEnabled: Boolean,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onClearSignature: () -> Unit,
) {
    val preview = state.signaturePreview
    if (preview == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPickImage, enabled = inputEnabled) { Text("Choose image") }
            OutlinedButton(onClick = onTakePhoto, enabled = inputEnabled) { Text("Take photo") }
        }
        Text(
            "PNG or JPG. A white background becomes transparent automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Checkerboard(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = 180.dp),
        ) {
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = "Signature preview",
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(8.dp),
                contentScale = ContentScale.Fit,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onPickImage, enabled = inputEnabled) {
                Text("Change image")
            }
            OutlinedButton(onClick = onTakePhoto, enabled = inputEnabled) {
                Text("Retake")
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (state.signatureStored) {
                    "Saved encrypted on this device for next time."
                } else {
                    "Used only for this run."
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClearSignature, enabled = inputEnabled) {
                Text("Remove signature")
            }
        }
    }
}

@Composable
private fun BatchSection(
    state: SignUiState,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onReset: () -> Unit,
) {
    val signed = state.signedOutputs
    val failed = state.items.count { it.status == SignItemStatus.FAILED }
    val noPlaceholder = state.items.count { it.status == SignItemStatus.NO_PLACEHOLDER }
    val total = state.items.size

    val container = when {
        state.signing -> MaterialTheme.colorScheme.surfaceVariant
        signed.isNotEmpty() -> MaterialTheme.colorScheme.primaryContainer
        failed > 0 -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val content = when {
        state.signing -> MaterialTheme.colorScheme.onSurfaceVariant
        signed.isNotEmpty() -> MaterialTheme.colorScheme.onPrimaryContainer
        failed > 0 -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.signing) {
                val progress = state.progress
                val done = progress?.completed ?: 0
                val tot = (progress?.total ?: total).coerceAtLeast(1)
                val frac = (done.toFloat() / tot).coerceIn(0f, 1f)
                Text(
                    "Signing PDFs",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth(),
                )
                val currentIndex = (done + 1).coerceAtMost(tot)
                val currentName = progress?.currentName
                Text(
                    buildString {
                        append("File $currentIndex of $tot")
                        if (!currentName.isNullOrBlank()) append(" · $currentName")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                BatchItemList(state.items)
            } else {
                val title = when {
                    signed.isNotEmpty() && total == 1 -> "Signed"
                    signed.isNotEmpty() -> "Signed ${signed.size} of $total PDFs"
                    failed > 0 -> "Couldn't sign"
                    total > 1 -> "No placeholders found"
                    else -> "No placeholder found"
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (signed.isNotEmpty()) {
                    val ph = signed.sumOf { it.placeholderCount }
                    val pages = signed.sumOf { it.signedPageCount }
                    Text(
                        buildString {
                            append(ph)
                            append(if (ph == 1) " placeholder" else " placeholders")
                            append(" filled across ")
                            append(signed.size)
                            append(if (signed.size == 1) " PDF" else " PDFs")
                            append(" (")
                            append(pages)
                            append(if (pages == 1) " page" else " pages")
                            append(").")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (signed.isNotEmpty() && failed > 0) {
                    Text(
                        "$failed failed.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (signed.isNotEmpty() && noPlaceholder > 0) {
                    Text(
                        "$noPlaceholder had no $PLACEHOLDER placeholder and " +
                            (if (noPlaceholder == 1) "was" else "were") + " skipped.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (signed.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = onSave,
                            enabled = !state.writing,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (signed.size == 1) "Save copy" else "Save ZIP")
                        }
                        OutlinedButton(
                            onClick = onShare,
                            enabled = !state.writing,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (signed.size == 1) "Share" else "Share ZIP")
                        }
                    }
                    Text(
                        if (signed.size == 1) {
                            signed.single().fileName
                        } else {
                            "${InputRules.ZIP_FILE_NAME} · ${signed.size} files"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.writing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                BatchItemList(state.items)
                TextButton(onClick = onReset, enabled = !state.writing) {
                    Text("Sign other PDFs")
                }
            }
        }
    }
}

@Composable
private fun BatchItemList(items: List<BatchItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item -> BatchItemRow(item) }
    }
}

@Composable
private fun BatchItemRow(item: BatchItem) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (item.status == SignItemStatus.SIGNING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                val dotColor = when (item.status) {
                    SignItemStatus.SIGNED -> MaterialTheme.colorScheme.primary
                    SignItemStatus.NO_PLACEHOLDER -> MaterialTheme.colorScheme.secondary
                    SignItemStatus.FAILED -> MaterialTheme.colorScheme.error
                    SignItemStatus.PENDING -> MaterialTheme.colorScheme.outline
                    SignItemStatus.SIGNING -> MaterialTheme.colorScheme.primary
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.source.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = when (item.status) {
                SignItemStatus.PENDING -> "Waiting"
                SignItemStatus.SIGNING -> "Signing…"
                SignItemStatus.SIGNED -> {
                    val out = item.signed
                    if (out != null) {
                        val ph = out.placeholderCount
                        val pg = out.signedPageCount
                        "$ph ${if (ph == 1) "placeholder" else "placeholders"} on " +
                            "$pg ${if (pg == 1) "page" else "pages"} · " +
                            "${InputRules.formatFileSize(out.sizeBytes)} → ${out.fileName}"
                    } else {
                        "Signed"
                    }
                }
                SignItemStatus.NO_PLACEHOLDER -> "No $PLACEHOLDER placeholder — skipped"
                SignItemStatus.FAILED -> item.reason ?: "Failed"
            }
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (item.status == SignItemStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun Checkerboard(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cell = 10.dp.toPx()
            val dark = Color(0xFFE6E9EE)
            var y = 0f
            var row = 0
            while (y < size.height) {
                var x = if (row % 2 == 0) 0f else cell
                while (x < size.width) {
                    drawRect(
                        color = dark,
                        topLeft = Offset(x, y),
                        size = Size(
                            minOf(cell, size.width - x),
                            minOf(cell, size.height - y),
                        ),
                    )
                    x += cell * 2
                }
                y += cell
                row++
            }
        }
        content()
    }
}

@Preview(showBackground = true)
@Composable
private fun SignScreenPreview() {
    PdfSignerTheme {
        SignScreen(
            state = SignUiState(signerName = "Budi Santoso"),
            snackbarHostState = remember { SnackbarHostState() },
            onPickPdf = {},
            onRemovePdf = {},
            onPickImage = {},
            onTakePhoto = {},
            onClearSignature = {},
            onNameChange = {},
            onSign = {},
            onSave = {},
            onShare = {},
            onReset = {},
            onDismissError = {},
        )
    }
}
