package com.pdfsigner.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pdfsigner.app.R

/**
 * Full-screen OSS license notice: component list plus the bundled
 * third-party license and NOTICE texts (PDFBox bundle, commons-logging).
 * No AGPL component is included — the server's PyMuPDF engine is not linked.
 */
@Composable
internal fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val licenses = remember {
        context.resources.openRawResource(R.raw.third_party_licenses)
            .bufferedReader().use { it.readText() }
    }
    val notices = remember {
        context.resources.openRawResource(R.raw.third_party_notices)
            .bufferedReader().use { it.readText() }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Open-source licenses",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "PDF Signer is an offline Android app. It ships no AGPL " +
                            "components — the server's PyMuPDF engine is not included.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LicenseEntry(
                        name = "Apache PDFBox 3.0.8",
                        detail = "pdfbox, pdfbox-io, fontbox — Apache License 2.0 " +
                            "(with bundled font licenses). PDF parsing, text extraction, " +
                            "and PDF writing.",
                    )
                    LicenseEntry(
                        name = "Apache Commons Logging 1.4.0",
                        detail = "Apache License 2.0 — logging facade used by PDFBox.",
                    )
                    LicenseEntry(
                        name = "Kotlin standard library & kotlinx.coroutines",
                        detail = "Apache License 2.0 — Kotlin runtime and coroutines.",
                    )
                    LicenseEntry(
                        name = "AndroidX (Core, Activity, Lifecycle, Compose, Material 3, SplashScreen)",
                        detail = "Apache License 2.0 — UI and Android support libraries.",
                    )
                    HorizontalDivider()
                    SectionHeading("Third-party notices")
                    MonoText(notices)
                    SectionHeading("Third-party license texts")
                    MonoText(licenses)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun LicenseEntry(name: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun MonoText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
}
