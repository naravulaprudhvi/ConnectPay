package com.connectpay.app.feature.requests.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeHelperTest {

    @Test
    fun `parseRequestId validates ConnectPay QR URLs and rejects invalid ones`() {
        assertEquals("req_12345678", QrCodeHelper.parseRequestId("connectpay://pay?requestId=req_12345678"))
        assertEquals("abc1234567", QrCodeHelper.parseRequestId("abc1234567"))
        assertNull(QrCodeHelper.parseRequestId("https://example.com?requestId=req_12345678"))
        assertNull(QrCodeHelper.parseRequestId("bad"))
    }

    @Test
    fun `previewEqualSplit handles exact paise division and remainder`() {
        val shares = QrCodeHelper.previewEqualSplit(10_000L, listOf("u1", "u2", "u3"))
        assertEquals(3_334L, shares["u1"])
        assertEquals(3_333L, shares["u2"])
        assertEquals(3_333L, shares["u3"])
        assertEquals(10_000L, shares.values.sum())
    }

    @Test
    fun `parseQrTarget distinguishes collections, share URLs, transfer receive QRs, and group requests`() {
        assertEquals(
            ScannedQrTarget.Collection("col_12345678", "deadbeef1234", "connectpay://collect?id=col_12345678&t=deadbeef1234"),
            QrCodeHelper.parseQrTarget("connectpay://collect?id=col_12345678&t=deadbeef1234"),
        )
        assertEquals(
            ScannedQrTarget.Collection("col_12345678", null, "https://connectpay.app/collect/col_12345678"),
            QrCodeHelper.parseQrTarget("https://connectpay.app/collect/col_12345678"),
        )
        assertEquals(
            ScannedQrTarget.UserTransfer("bob_uid_01"),
            QrCodeHelper.parseQrTarget(QrCodeHelper.buildUserReceiveQrPayload("bob_uid_01")),
        )
        assertNull(QrCodeHelper.parseQrTarget("https://evil.example/collect/col_12345678"))
    }
}
