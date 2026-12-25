package com.pdfsigner.app.ui

import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.remember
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
import com.pdfsigner.app.sign.InputRules
import com.pdfsigner.app.sign.SignUiState
import com.pdfsigner.app.sign.SignViewModel
import com.pdfsigner.engine.PLACEHOLDER
import com.pdfsigner.engine.SignLimits

/**
 * Stateful entry point: wires SAF/camera launchers and one-shot effects
 * (share chooser, snackbar) to the ViewModel.
 */
@Composable
fun SignRoute(viewModel: SignViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.onPdfPicked(uri) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) viewModel.onImagePicked(uri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok -> viewModel.onCameraResult(ok) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri -> if (uri != null) viewModel.saveTo(uri) }

    LaunchedEffect(state.toast) {
        val msg = state.toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.onToastShown()
    }

    LaunchedEffect(state.shareUri) {
        val uri = state.shareUri ?: return@LaunchedEffect
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share signed PDF"))
        viewModel.onShareLaunched()
    }

    SignScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onPickPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
        onPickImage = {
            imagePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onTakePhoto = {
            viewModel.createCaptureUri()?.let { cameraLauncher.launch(it) }
        },
        onNameChange = viewModel::onNameChange,
        onSign = viewModel::sign,
        onSave = { state.signed?.let { saveLauncher.launch(it.fileName) } },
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
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onNameChange: (String) -> Unit,
    onSign: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onReset: () -> Unit,
    onDismissError: () -> Unit,
) {
    val inputEnabled = !state.signing && !state.writing
    val canSign = inputEnabled &&
        state.pdf != null &&
        state.signature != null &&
        state.signerName.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PDF Signer", fontWeight = FontWeight.SemiBold) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Sign $PLACEHOLDER placeholders offline — nothing leaves your device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.error?.let { message ->
                ErrorBanner(message, onDismissError)
            }

            StepCard(step = 1, title = "PDF document") {
                PdfSection(
                    state = state,
                    inputEnabled = inputEnabled,
                    onPickPdf = onPickPdf,
                )
            }

            StepCard(step = 2, title = "Signature") {
                SignatureSection(
                    state = state,
                    inputEnabled = inputEnabled,
                    onPickImage = onPickImage,
                    onTakePhoto = onTakePhoto,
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
                    )
                } else {
                    Text("Sign PDF")
                }
            }

            if (state.signing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    "Signing on-device…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.signed?.let { signed ->
                SignedSection(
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
) {
    val pdf = state.pdf
    if (pdf == null) {
        Button(onClick = onPickPdf, enabled = inputEnabled) { Text("Choose PDF") }
        Text(
            "Pick a PDF that contains the $PLACEHOLDER placeholder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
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
            TextButton(onClick = onPickPdf, enabled = inputEnabled) { Text("Change") }
        }
    }
}

@Composable
private fun SignatureSection(
    state: SignUiState,
    inputEnabled: Boolean,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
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
    }
}

@Composable
private fun SignedSection(
    state: SignUiState,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onReset: () -> Unit,
) {
    val signed = state.signed ?: return
    val noPlaceholder = signed.placeholderCount == 0
    val container = if (noPlaceholder) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val content = if (noPlaceholder) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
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
            if (noPlaceholder) {
                Text(
                    "No placeholder found",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "No $PLACEHOLDER placeholder was found in this PDF, so nothing was changed.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onReset, enabled = !state.writing) {
                    Text("Choose another PDF")
                }
            } else {
                Text(
                    "Signed",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val ph = signed.placeholderCount
                val pages = signed.signedPageCount
                Text(
                    buildString {
                        append(ph)
                        append(if (ph == 1) " placeholder" else " placeholders")
                        append(" filled on ")
                        append(pages)
                        append(if (pages == 1) " page" else " pages")
                        append('.')
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    signed.fileName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onSave,
                        enabled = !state.writing,
                        modifier = Modifier.weight(1f),
                    ) { Text("Save copy") }
                    OutlinedButton(
                        onClick = onShare,
                        enabled = !state.writing,
                        modifier = Modifier.weight(1f),
                    ) { Text("Share") }
                }
                if (state.writing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                TextButton(onClick = onReset, enabled = !state.writing) {
                    Text("Sign another PDF")
                }
            }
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
            onPickImage = {},
            onTakePhoto = {},
            onNameChange = {},
            onSign = {},
            onSave = {},
            onShare = {},
            onReset = {},
            onDismissError = {},
        )
    }
}
