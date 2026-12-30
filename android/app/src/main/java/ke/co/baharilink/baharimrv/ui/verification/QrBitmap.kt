package ke.co.baharilink.baharimrv.ui.verification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import ke.co.baharilink.baharimrv.domain.DEFAULT_QR_SIZE_PX
import ke.co.baharilink.baharimrv.domain.QR_IMAGE_MAX_DIMENSION
import ke.co.baharilink.baharimrv.domain.calculateImageSampleSize
import ke.co.baharilink.baharimrv.domain.decodeQrPayload
import ke.co.baharilink.baharimrv.domain.encodeQrMatrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Renders QR pixels off the main thread; Compose only holds the resulting ImageBitmap. */
@Composable
fun rememberQrImageBitmap(content: String, sizePx: Int = DEFAULT_QR_SIZE_PX): State<ImageBitmap?> =
    produceState<ImageBitmap?>(initialValue = null, key1 = content, key2 = sizePx) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val grid = encodeQrMatrix(content, sizePx)
                Bitmap.createBitmap(grid.pixels, grid.width, grid.height, Bitmap.Config.ARGB_8888).asImageBitmap()
            }.getOrNull()
        }
    }

/**
 * Decodes a QR code from a user-picked image URI with bounds-first sampling so
 * large screenshots cannot exhaust memory.
 */
suspend fun decodeQrFromImageUri(context: Context, uri: Uri): String? {
    val bitmap: Bitmap = try {
        withContext(Dispatchers.IO) {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            } ?: return@withContext null
            val width = boundsOptions.outWidth
            val height = boundsOptions.outHeight
            if (width <= 0 || height <= 0) return@withContext null
            val sample = calculateImageSampleSize(width, height, QR_IMAGE_MAX_DIMENSION)
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } ?: return null

    return try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        withContext(Dispatchers.Default) { decodeQrPayload(width, height, pixels) }
    } finally {
        bitmap.recycle()
    }
}
