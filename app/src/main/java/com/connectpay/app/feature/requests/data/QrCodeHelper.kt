package com.connectpay.app.feature.requests.data

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

sealed interface ScannedQrTarget {
    data class Collection(
        val collectionId: String,
        val qrToken: String?,
        val rawPayload: String,
    ) : ScannedQrTarget

    data class GroupRequest(
        val requestId: String,
        val rawPayload: String,
    ) : ScannedQrTarget

    data class UserTransfer(
        val recipientUid: String,
    ) : ScannedQrTarget
}

object QrCodeHelper {

    private val REQUEST_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")
    private val UID_REGEX = Regex("^[A-Za-z0-9_-]{3,128}$")

    fun buildUserReceiveQrPayload(uid: String): String =
        "connectpay://transfer?uid=${uid.trim()}"

    fun parseQrTarget(rawPayload: String): ScannedQrTarget? {
        val trimmed = rawPayload.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("connectpay://")) {
            return try {
                val uri = URI(trimmed)
                val params = parseQueryParams(uri.rawQuery)
                when (uri.host) {
                    "collect" -> {
                        val id = params["id"]?.takeIf { REQUEST_ID_REGEX.matches(it) } ?: return null
                        val token = params["t"]?.takeIf { it.isNotBlank() }
                        ScannedQrTarget.Collection(id, token, trimmed)
                    }
                    "pay" -> {
                        val reqId = params["requestId"]?.takeIf { REQUEST_ID_REGEX.matches(it) } ?: return null
                        ScannedQrTarget.GroupRequest(reqId, trimmed)
                    }
                    "transfer" -> {
                        val uid = params["uid"]?.takeIf { UID_REGEX.matches(it) } ?: return null
                        ScannedQrTarget.UserTransfer(uid)
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        if (trimmed.startsWith("https://connectpay.app/collect/")) {
            return try {
                val uri = URI(trimmed)
                val segments = (uri.path ?: "").split("/").filter { it.isNotBlank() }
                if (segments.size != 2 || segments[0] != "collect") return null
                val colId = URLDecoder.decode(segments[1], StandardCharsets.UTF_8.name()).trim()
                if (!REQUEST_ID_REGEX.matches(colId)) return null
                val token = parseQueryParams(uri.rawQuery)["t"]?.takeIf { it.isNotBlank() }
                ScannedQrTarget.Collection(colId, token, trimmed)
            } catch (_: Exception) {
                null
            }
        }

        return trimmed.takeIf { REQUEST_ID_REGEX.matches(it) }
            ?.let { ScannedQrTarget.GroupRequest(it, trimmed) }
    }

    fun parseRequestId(rawPayload: String): String? =
        (parseQrTarget(rawPayload) as? ScannedQrTarget.GroupRequest)?.requestId

    fun parseCollectionId(rawPayload: String): String? =
        (parseQrTarget(rawPayload) as? ScannedQrTarget.Collection)?.collectionId

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val parts = pair.split("=", limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank()) {
                    parts[0] to URLDecoder.decode(parts[1], StandardCharsets.UTF_8.name()).trim()
                } else {
                    null
                }
            }
            .toMap()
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
            val hints = mapOf(EncodeHintType.MARGIN to 2)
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
