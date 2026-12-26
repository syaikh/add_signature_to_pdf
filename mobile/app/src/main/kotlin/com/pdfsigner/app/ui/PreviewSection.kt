package com.pdfsigner.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pdfsigner.app.sign.PreviewPageUi
import com.pdfsigner.app.sign.PreviewState
import com.pdfsigner.engine.PLACEHOLDER
import kotlin.math.roundToInt

/**
 * Step 4: renders the first picked PDF's placeholder pages with overlay:
 * orange dashed = detected placeholder, blue box + signature bitmap = where
 * the signature will be drawn (exact engine image rect).
 */
@Composable
internal fun PreviewSection(
    state: PreviewState,
    signaturePreview: Bitmap?,
    pdfCount: Int,
) {
    when (state) {
        PreviewState.Idle -> Text(
            "Choose a PDF, add a signature and enter the signer name to see where the signature will appear.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        PreviewState.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                "Analyzing and rendering preview…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        is PreviewState.NoPlaceholder -> Text(
            "No $PLACEHOLDER placeholder found in ${state.sourceName}. This PDF will not be changed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        is PreviewState.Failed -> Text(
            "Preview unavailable — ${state.message} You can still try signing.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )

        is PreviewState.Ready -> ReadyPreview(state, signaturePreview, pdfCount)
    }
}

@Composable
private fun ReadyPreview(
    state: PreviewState.Ready,
    signaturePreview: Bitmap?,
    pdfCount: Int,
) {
    val placeholderPages = state.pages.size + state.hiddenPlaceholderPages
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            buildString {
                append(state.sourceName)
                if (pdfCount > 1) append(" (first of $pdfCount PDFs)")
            },
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
        )
        Text(
            buildString {
                append(state.placeholderCount)
                append(if (state.placeholderCount == 1) " placeholder" else " placeholders")
                append(" on ")
                append(placeholderPages)
                append(if (placeholderPages == 1) " of " else " of ")
                append(state.totalPages)
                append(if (state.totalPages == 1) " page" else " pages")
                append(". Orange = placeholder · Blue = signature.")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.pages.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.pages.forEach { page ->
                    PreviewPageCard(page, signaturePreview)
                }
            }
        }
        if (state.hiddenPlaceholderPages > 0) {
            Text(
                "+${state.hiddenPlaceholderPages} more placeholder " +
                    (if (state.hiddenPlaceholderPages == 1) "page" else "pages") +
                    " not shown.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PreviewPageCard(
    page: PreviewPageUi,
    signaturePreview: Bitmap?,
) {
    val ratio = page.bitmap.width.toFloat() / page.bitmap.height.toFloat()
    val shape = RoundedCornerShape(6.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .height(280.dp)
                .aspectRatio(ratio)
                .clip(shape)
                .background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        ) {
            Image(
                bitmap = page.bitmap.asImageBitmap(),
                contentDescription = "Preview of page ${page.pageNumber}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            val sigImage = remember(signaturePreview) { signaturePreview?.asImageBitmap() }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                val orange = Color(0xFFD97706)
                page.placeholderRects.forEach { r ->
                    drawRect(
                        color = orange,
                        topLeft = Offset(r.x0 * size.width, r.y0 * size.height),
                        size = Size(r.width * size.width, r.height * size.height),
                        style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
                    )
                }
                val blue = Color(0xFF1B5E9B)
                page.imageRects.forEach { r ->
                    val tl = Offset(r.x0 * size.width, r.y0 * size.height)
                    val sz = Size(r.width * size.width, r.height * size.height)
                    drawRect(color = blue.copy(alpha = 0.10f), topLeft = tl, size = sz)
                    if (sigImage != null && sz.width >= 1f && sz.height >= 1f) {
                        drawImage(
                            image = sigImage,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(sigImage.width, sigImage.height),
                            dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                            dstSize = IntSize(
                                sz.width.roundToInt().coerceAtLeast(1),
                                sz.height.roundToInt().coerceAtLeast(1),
                            ),
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                    drawRect(
                        color = blue,
                        topLeft = tl,
                        size = sz,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
        Text(
            "Page ${page.pageNumber}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
