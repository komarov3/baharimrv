package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter

const val DEFAULT_QR_SIZE_PX: Int = 512
const val QR_IMAGE_MAX_DIMENSION: Int = 1600

/** Pure JVM pixel grid so QR encoding and round-trip decoding need no Android Bitmap. */
data class QrPixelGrid(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    override fun equals(other: Any?): Boolean =
        other is QrPixelGrid && width == other.width && height == other.height && pixels.contentEquals(other.pixels)

    override fun hashCode(): Int = 31 * (31 * width + height) + pixels.contentHashCode()
}

fun encodeQrMatrix(content: String, sizePx: Int = DEFAULT_QR_SIZE_PX): QrPixelGrid {
    if (!(content.isNotBlank())) throw CopyFailure(UiText(R.string.qr_err_content_blank))
    if (!(sizePx in 32..4096)) throw CopyFailure(UiText(R.string.qr_err_size_range))
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        sizePx,
        sizePx,
        mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8"),
    )
    val dark = 0xFF000000.toInt()
    val light = 0xFFFFFFFF.toInt()
    val pixels = IntArray(matrix.width * matrix.height)
    var index = 0
    for (y in 0 until matrix.height) {
        for (x in 0 until matrix.width) {
            pixels[index++] = if (matrix.get(x, y)) dark else light
        }
    }
    return QrPixelGrid(width = matrix.width, height = matrix.height, pixels = pixels)
}

/**
 * Decodes a QR code from ARGB pixel arrays. Pure JVM; returns null when no QR code
 * can be read rather than throwing at the caller.
 */
fun decodeQrPayload(width: Int, height: Int, pixels: IntArray): String? {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return null
    val source = RGBLuminanceSource(width, height, pixels)
    val hints = mapOf<DecodeHintType, Any>(DecodeHintType.TRY_HARDER to true)
    val reader = QRCodeReader()
    for (candidate in listOf(source, InvertedLuminanceSource(source))) {
        try {
            val result = reader.decode(BinaryBitmap(HybridBinarizer(candidate)), hints)
            result?.text?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (_: NotFoundException) {
            // Try the next candidate (e.g. inverted colours).
        } catch (_: Exception) {
            // Format/checksum error: fall through to next candidate.
        }
    }
    return null
}

/** Power-of-two sample size so huge screenshots stay within a ~maxDimension bound. */
fun calculateImageSampleSize(width: Int, height: Int, maxDimension: Int = QR_IMAGE_MAX_DIMENSION): Int {
    if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
    var sample = 1
    while (maxOf(width, height) / sample > maxDimension) {
        sample *= 2
    }
    return sample
}
