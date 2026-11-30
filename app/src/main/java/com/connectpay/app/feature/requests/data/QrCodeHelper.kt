package com.connectpay.app.feature.requests.data

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object QrCodeHelper {

    private val REQUEST_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")

    fun parseRequestId(rawPayload: String): String? {
        val trimmed = rawPayload.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("connectpay://")) {
            return try {
                val uri = URI(trimmed)
                if (uri.host != "pay") return null
                val query = uri.rawQuery ?: return null
                val reqId = query.split("&")
                    .mapNotNull { pair ->
                        val parts = pair.split("=", limit = 2)
                        if (parts.size == 2 && parts[0] == "requestId") {
                            URLDecoder.decode(parts[1], StandardCharsets.UTF_8.name()).trim()
                        } else {
                            null
                        }
                    }
                    .firstOrNull()
                    .orEmpty()
                reqId.takeIf { REQUEST_ID_REGEX.matches(it) }
            } catch (_: Exception) {
                null
            }
        }
        return trimmed.takeIf { REQUEST_ID_REGEX.matches(it) }
    }

    /**
     * Client-side preview calculation matching server `calculateEqualSplit` paise distribution.
     */
    fun previewEqualSplit(totalAmountMinor: Long, participantIds: List<String>): Map<String, Long> {
        if (totalAmountMinor <= 0L || participantIds.isEmpty()) return emptyMap()
        val n = participantIds.size.toLong()
        val base = totalAmountMinor / n
        val remainder = (totalAmountMinor % n).toInt()
        return participantIds.mapIndexed { index, uid ->
            uid to (base + if (index < remainder) 1L else 0L)
        }.toMap()
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 512): Bitmap? {
        if (payload.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        } catch (_: Exception) {
            null
        }
    }
}
