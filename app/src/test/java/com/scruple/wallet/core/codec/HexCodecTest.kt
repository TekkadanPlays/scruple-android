package com.scruple.wallet.core.codec

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.scruple.wallet.core.model.BalanceSummary
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HexCodecTest {

    @Test
    fun hexRoundTrip() {
        val raw = byteArrayOf(0x00, 0x0f, 0x7a, 0xde.toByte(), 0xff.toByte())
        val hex = HexCodec.encode(raw)
        assertEquals("000f7adeff", hex)
        assertArrayEquals(raw, HexCodec.decode(hex))
        assertArrayEquals(raw, HexCodec.decode("0x000F7ADEFF"))
    }

    @Test
    fun serializationAndCoroutinesWork() = runTest {
        val original = BalanceSummary(
            confirmedAtomic = 123_456_789L,
            unconfirmedAtomic = 5_000L,
            immatureAtomic = 0L,
        )
        val encoded = Json.encodeToString(original)
        val decoded = Json.decodeFromString<BalanceSummary>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun qrCodeMatrixGenerationWorks() {
        val matrix = QRCodeWriter().encode("scruple:test-address", BarcodeFormat.QR_CODE, 64, 64)
        assertEquals(64, matrix.width)
        assertEquals(64, matrix.height)
        var setBits = 0
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                if (matrix.get(x, y)) setBits++
            }
        }
        assertTrue("QR code should contain dark modules", setBits > 100)
    }
}
