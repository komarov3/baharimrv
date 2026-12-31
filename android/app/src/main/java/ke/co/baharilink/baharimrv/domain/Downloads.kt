package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody

/**
 * Streams a server response into app-scoped storage, which needs no runtime
 * permission, and returns a human-readable description of where it landed.
 */
suspend fun Context.saveDownload(folder: String, suggestedName: String, body: ResponseBody): UiText =
    withContext(Dispatchers.IO) {
        val root = File(this@saveDownload.getExternalFilesDir(null) ?: this@saveDownload.cacheDir, folder)
        root.mkdirs()
        val file = File(root, suggestedName.safeFileName())
        file.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        body.close()
        UiText(R.string.download_saved_summary, listOf(file.name, file.length()))
    }

/** Server-supplied names are treated as untrusted input: no path separators survive. */
private fun String.safeFileName(): String =
    map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
        .joinToString("")
        .trim('_')
        .ifBlank { "download" }
