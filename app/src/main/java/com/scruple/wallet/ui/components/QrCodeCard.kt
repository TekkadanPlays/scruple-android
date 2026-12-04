package com.scruple.wallet.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.theme.scrupleColors

/**
 * Generates a crisp black-on-white QR [Bitmap] via ZXing [QRCodeWriter].
 * Returns `null` if [content] is blank or cannot be encoded.
 */
fun generateQrBitmap(
    content: String,
    sizePx: Int = 512,
    quietZone: Int = 2,
): Bitmap? {
    if (content.isBlank() || sizePx <= 0) return null
    return runCatching {
        val hints = mapOf(
            EncodeHintType.MARGIN to quietZone,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val offset = y * w
            for (x in 0 until w) {
                pixels[offset + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
            }
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }.getOrNull()
}

/**
 * High-contrast QR container that always renders dark modules on a pure white surface
 * (even in dark mode) for reliable camera scanning.
 */
@Composable
fun QrCodeCard(
    content: String,
    modifier: Modifier = Modifier,
    qrSize: Dp = 220.dp,
    caption: String? = null,
) {
    val bitmap = remember(content) { generateQrBitmap(content) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        Surface(
            shape = RoundedCornerShape(ScrupleRadius.lg),
            color = Color.White,
            border = BorderStroke(ScrupleStroke.hairline, MaterialTheme.scrupleColors.hairline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(
                modifier = Modifier
                    .background(Color.White)
                    .padding(ScrupleSpacing.md),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "QR code",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(qrSize),
                    )
                } else {
                    Box(
                        modifier = Modifier.size(qrSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Unable to render QR",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.scrupleColors.negative,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (!caption.isNullOrBlank()) {
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
