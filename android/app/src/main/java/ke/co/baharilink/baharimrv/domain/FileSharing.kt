package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.util.LocalePreferences

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody

data class SharedDownload(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localFile: File,
    val contentUri: Uri,
    val savedToDownloads: Boolean,
) {
    /** Named by resource so the surface renders the sentence in the language the user picked. */
    val descriptionText: UiText
        get() = UiText(
            if (savedToDownloads) R.string.share_saved_downloads else R.string.share_saved_app_storage,
            listOf(fileName),
        )
}

suspend fun Context.saveSharedDownload(
    subfolder: String,
    suggestedName: String,
    mimeType: String?,
    body: ResponseBody,
): SharedDownload = withContext(Dispatchers.IO) {
    val resolvedName = suggestedName.safeShareFileName()
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(resolvedName)

    val exportDir = File(cacheDir, "exports/$subfolder").apply { mkdirs() }
    val target = uniqueChildFile(exportDir, resolvedName)
    body.byteStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
    body.close()

    var savedToDownloads = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, target.name)
            put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/BahariMRV/$subfolder")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val itemUri = contentResolver.insert(collection, values)
        if (itemUri != null) {
            runCatching {
                contentResolver.openOutputStream(itemUri)?.use { out ->
                    target.inputStream().use { it.copyTo(out) }
                } ?: error("Unable to open Downloads destination")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(itemUri, values, null, null)
                savedToDownloads = true
            }.onFailure {
                runCatching { contentResolver.delete(itemUri, null, null) }
            }
        }
    }

    val providerUri = FileProvider.getUriForFile(
        this@saveSharedDownload,
        "${this@saveSharedDownload.packageName}.fileprovider",
        target,
    )
    SharedDownload(
        fileName = target.name,
        mimeType = resolvedMime,
        sizeBytes = target.length(),
        localFile = target,
        contentUri = providerUri,
        savedToDownloads = savedToDownloads,
    )
}

/** Chooser titles in the language picked inside the app, not the device default. */
private val Context.appCopy: android.content.res.Resources
    get() = LocalePreferences.wrapContext(this).resources

fun Context.openSharedFile(item: SharedDownload): Boolean {
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.contentUri, item.mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        startActivity(Intent.createChooser(view, appCopy.getString(R.string.share_chooser_open, item.fileName)))
        true
    }.getOrElse { it is ActivityNotFoundException && false }
}

fun Context.shareSharedFile(item: SharedDownload): Boolean {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType
        putExtra(Intent.EXTRA_STREAM, item.contentUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        startActivity(Intent.createChooser(send, appCopy.getString(R.string.share_chooser_share, item.fileName)))
        true
    }.getOrDefault(false)
}

fun String.safeShareFileName(): String =
    map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
        .joinToString("")
        .trim('_')
        .ifBlank { "download" }

private fun uniqueChildFile(dir: File, name: String): File {
    val direct = File(dir, name)
    if (!direct.exists()) return direct
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, dot)
    val ext = name.substring(dot)
    var counter = 1
    while (true) {
        val candidate = File(dir, "$stem-$counter$ext")
        if (!candidate.exists()) return candidate
        counter++
    }
}

private fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "pdf" -> "application/pdf"
    "json" -> "application/json"
    "zip" -> "application/zip"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "csv" -> "text/csv"
    else -> "application/octet-stream"
}
