package ke.co.baharilink.baharimrv.location

import java.io.File

const val TEMP_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

private fun isDirectChildOf(file: File, directory: File): Boolean =
    runCatching { file.canonicalFile.parentFile == directory.canonicalFile }.getOrDefault(false)

fun isTemporaryCameraFile(file: File, cacheDir: File): Boolean =
    isDirectChildOf(file, File(cacheDir, "camera"))

fun isTemporaryVoiceFile(file: File, cacheDir: File): Boolean =
    isDirectChildOf(file, cacheDir) && file.name.startsWith("voice-") && file.name.endsWith(".m4a")

/**
 * Deletes only app-owned temporary camera captures from `cacheDir/camera`.
 * Gallery originals and external media URIs are never inside that directory.
 */
fun deleteTemporaryCameraFile(file: File, cacheDir: File): Boolean =
    isTemporaryCameraFile(file, cacheDir) && file.isFile && runCatching { file.delete() }.getOrDefault(false)

fun cleanupOldCaptureTempFiles(
    cacheDir: File,
    maxAgeMs: Long = TEMP_FILE_MAX_AGE_MS,
    nowMs: Long = System.currentTimeMillis(),
): Int {
    val cutoff = nowMs - maxAgeMs
    var deleted = 0
    val cameraDir = File(cacheDir, "camera")
    cameraDir.listFiles()?.forEach { file ->
        if (file.isFile && file.lastModified() in 1..cutoff && runCatching { file.delete() }.getOrDefault(false)) {
            deleted++
        }
    }
    cacheDir.listFiles()?.forEach { file ->
        if (isTemporaryVoiceFile(file, cacheDir) && file.lastModified() in 1..cutoff &&
            runCatching { file.delete() }.getOrDefault(false)
        ) {
            deleted++
        }
    }
    return deleted
}
