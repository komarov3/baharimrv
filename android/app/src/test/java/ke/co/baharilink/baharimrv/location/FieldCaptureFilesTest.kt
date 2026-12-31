package ke.co.baharilink.baharimrv.location

import java.io.File
import java.nio.file.Files
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.domain.coordinateSourceLabel
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.domain.CoordinateSourceTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldCaptureFilesTest {
    @Test
    fun temporaryFileGuardsOnlyMatchAppOwnedCachePaths() {
        val cache = Files.createTempDirectory("field-cache").toFile()
        try {
            val cameraDir = File(cache, "camera").apply { mkdirs() }
            val cameraFile = File(cameraDir, "camera-1.jpg").apply { writeBytes(byteArrayOf(1)) }
            val nestedCamera = File(File(cameraDir, "nested").apply { mkdirs() }, "camera-2.jpg").apply { writeBytes(byteArrayOf(1)) }
            val voice = File(cache, "voice-abc.m4a").apply { writeBytes(byteArrayOf(1)) }
            val outside = File(cache.parentFile, "gallery-photo.jpg").apply { writeBytes(byteArrayOf(1)) }
            val otherCache = File(cache, "other.jpg").apply { writeBytes(byteArrayOf(1)) }

            assertTrue(isTemporaryCameraFile(cameraFile, cache))
            assertFalse(isTemporaryCameraFile(nestedCamera, cache))
            assertTrue(isTemporaryVoiceFile(voice, cache))

            assertTrue(deleteTemporaryCameraFile(cameraFile, cache))
            assertFalse(cameraFile.exists())
            assertFalse(deleteTemporaryCameraFile(outside, cache))
            assertTrue(outside.exists())
            assertFalse(deleteTemporaryCameraFile(otherCache, cache))
            assertTrue(otherCache.exists())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun cleanupRemovesOnlyTempCapturesOlderThan24Hours() {
        val cache = Files.createTempDirectory("field-cleanup").toFile()
        try {
            val now = 1_800_000_000_000L
            val oldCutoff = now - TEMP_FILE_MAX_AGE_MS - 60_000L
            val freshTime = now - 60_000L
            val cameraDir = File(cache, "camera").apply { mkdirs() }
            val oldCamera = File(cameraDir, "old.jpg").apply { writeBytes(byteArrayOf(1)); setLastModified(oldCutoff) }
            val freshCamera = File(cameraDir, "fresh.jpg").apply { writeBytes(byteArrayOf(1)); setLastModified(freshTime) }
            val oldVoice = File(cache, "voice-old.m4a").apply { writeBytes(byteArrayOf(1)); setLastModified(oldCutoff) }
            val freshVoice = File(cache, "voice-new.m4a").apply { writeBytes(byteArrayOf(1)); setLastModified(freshTime) }
            val unrelated = File(cache, "keep-me.bin").apply { writeBytes(byteArrayOf(1)); setLastModified(oldCutoff) }

            val deleted = cleanupOldCaptureTempFiles(cache, nowMs = now)
            assertEquals(2, deleted)
            assertFalse(oldCamera.exists())
            assertFalse(oldVoice.exists())
            assertTrue(freshCamera.exists())
            assertTrue(freshVoice.exists())
            assertTrue(unrelated.exists())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun coordinateLabelsNeverCallManualOrNetworkSatelliteGps() {
        val gps = coordinateSourceLabel("gps", "4.0")
        assertEquals(UiText(R.string.coord_label_gps, listOf("4.0")), gps.text)
        assertEquals(CoordinateSourceTone.VERIFIED_GPS, gps.tone)

        val network = coordinateSourceLabel("network", "12")
        assertEquals(UiText(R.string.coord_label_network, listOf("12")), network.text)
        assertNotEquals(R.string.coord_label_gps, network.text.id)

        val manual = coordinateSourceLabel("manual", "5")
        assertEquals(UiText(R.string.coord_label_manual), manual.text)
        assertNotEquals(R.string.coord_label_gps, manual.text.id)

        val unrecorded = coordinateSourceLabel("unrecorded", null)
        assertEquals(UiText(R.string.coord_label_unrecorded), unrecorded.text)
        assertNotEquals(R.string.coord_label_gps, unrecorded.text.id)
    }
}
