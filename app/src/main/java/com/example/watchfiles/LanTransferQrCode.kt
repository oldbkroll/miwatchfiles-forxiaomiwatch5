package com.example.watchfiles

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

internal fun lanTransferBrowserUrl(endpoint: String, accessCode: String): String =
    "${endpoint.trimEnd('/')}/?code=$accessCode"

@Composable
internal fun LanTransferQrCode(value: String) {
    val bitmap = remember(value) { createLanTransferQrBitmap(value) }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "局域网传输二维码",
        modifier = Modifier.size(184.dp),
        contentScale = ContentScale.Fit,
    )
}

private fun createLanTransferQrBitmap(value: String): Bitmap {
    val matrix = QRCodeWriter().encode(
        value,
        BarcodeFormat.QR_CODE,
        QR_CODE_SIZE,
        QR_CODE_SIZE,
        mapOf(EncodeHintType.MARGIN to QR_CODE_MARGIN_MODULES),
    )
    val pixels = IntArray(QR_CODE_SIZE * QR_CODE_SIZE) { index ->
        val x = index % QR_CODE_SIZE
        val y = index / QR_CODE_SIZE
        if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
    }
    return Bitmap.createBitmap(pixels, QR_CODE_SIZE, QR_CODE_SIZE, Bitmap.Config.ARGB_8888)
}

private const val QR_CODE_SIZE = 256
private const val QR_CODE_MARGIN_MODULES = 2
