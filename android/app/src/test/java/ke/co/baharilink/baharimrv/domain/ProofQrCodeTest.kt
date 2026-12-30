package ke.co.baharilink.baharimrv.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofQrCodeTest {
    @Test fun `encoded matrix has expected dimensions and non-blank pixels`() {
        val content = "https://api.example.org/api/v1/public/proofs/550e8400-e29b-41d4-a716-446655440000"
        val grid = encodeQrMatrix(content, sizePx = 320)
        assertEquals(320, grid.width)
        assertEquals(320, grid.height)
        assertEquals(320 * 320, grid.pixels.size)
        val dark = 0xFF000000.toInt()
        val light = 0xFFFFFFFF.toInt()
        assertTrue(grid.pixels.any { it == dark })
        assertTrue(grid.pixels.any { it == light })
    }

    @Test fun `QR payload round trips through ZXing reader without Android Bitmap`() {
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        val url = proofQrContent(uuid, null, "https://api.example.org")
        val grid = encodeQrMatrix(url, sizePx = 400)
        val decoded = decodeQrPayload(grid.width, grid.height, grid.pixels)
        assertEquals(url, decoded)
        assertEquals(uuid, parseProofReference(decoded))
    }

    @Test fun `decoder rejects blank or invalid pixel buffers safely`() {
        assertNull(decodeQrPayload(16, 16, IntArray(16 * 16) { 0xFFFFFFFF.toInt() }))
        assertNull(decodeQrPayload(16, 16, IntArray(4)))
        assertNull(decodeQrPayload(0, 16, IntArray(0)))
    }

    @Test fun `image sample size keeps huge screenshots bounded`() {
        assertEquals(8, calculateImageSampleSize(8000, 6000, 1600))
        assertEquals(1, calculateImageSampleSize(400, 300, 1600))
        assertEquals(1, calculateImageSampleSize(1600, 1200, 1600))
        assertEquals(1, calculateImageSampleSize(0, 0, 1600))
        assertEquals(4, calculateImageSampleSize(6400, 1000, 1600))
    }
}
