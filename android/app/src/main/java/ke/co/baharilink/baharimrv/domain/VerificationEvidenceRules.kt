package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import okhttp3.ResponseBody
import retrofit2.HttpException

const val MAX_EVIDENCE_BYTES: Long = 25L * 1024 * 1024

enum class HashVerification { MATCHED, NOT_RECORDED, MISMATCH }

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.US, it) }

fun sha256Verification(bytes: ByteArray, expectedSha256: String?): HashVerification {
    val expected = expectedSha256?.trim().orEmpty()
    if (expected.isEmpty()) return HashVerification.NOT_RECORDED
    return if (sha256Hex(bytes).equals(expected, ignoreCase = true)) {
        HashVerification.MATCHED
    } else {
        HashVerification.MISMATCH
    }
}

fun survivalPercentLabel(aliveCount: Int, plantedCount: Int): String {
    if (plantedCount <= 0) return "—"
    val percent = aliveCount.toDouble() * 100.0 / plantedCount.toDouble()
    return String.format(Locale.US, "%.1f%%", percent)
}

/** Chip text for where a record's coordinates came from; only "gps" may claim satellite GPS. */
fun verificationCoordinateSourceText(source: String?): UiText = when (source?.trim()?.lowercase()) {
    "gps" -> UiText(R.string.ver_coord_satellite_gps)
    "network" -> UiText(R.string.ver_coord_network)
    "manual" -> UiText(R.string.ver_coord_manual)
    else -> UiText(R.string.ver_coord_unrecorded)
}

fun coordinateSourceIsSatellite(source: String?): Boolean = source?.trim()?.equals("gps", ignoreCase = true) == true

/** The attestation state a proof row is stamped with. */
fun attestationBadgeText(signed: Boolean): UiText =
    if (signed) UiText(R.string.ver_badge_signed) else UiText(R.string.ver_badge_unsigned)

fun coordinateSourceIsNonSatellite(source: String?): Boolean = !coordinateSourceIsSatellite(source)

/**
 * Reads a streaming body into memory with a hard byte ceiling and closes it.
 * Throws [IOException] with a clear message when the limit is exceeded.
 */
fun readResponseBytesLimited(body: ResponseBody, maxBytes: Long = MAX_EVIDENCE_BYTES): ByteArray {
    require(maxBytes > 0) { "maxBytes must be positive" }
    val declared = body.contentLength()
    if (declared > maxBytes) {
        body.close()
        throw IOException("Media file is ${declared / (1024 * 1024)} MB, above the ${maxBytes / (1024 * 1024)} MB limit.")
    }
    body.use { responseBody ->
        responseBody.byteStream().use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Media file exceeds the ${maxBytes / (1024 * 1024)} MB size limit.")
                }
                buffer.write(chunk, 0, read)
            }
            return buffer.toByteArray()
        }
    }
}

fun isReportDocumentKind(kind: String?): Boolean {
    val normalized = kind?.trim()?.lowercase() ?: return false
    return normalized.contains("pdd") || normalized.contains("monitoring_report") || normalized.contains("monitoring report")
}

/** Deduplicates by document id, keeping server project-list order first. */
fun mergeDocuments(primary: List<DocumentDto>, secondary: List<DocumentDto>): List<DocumentDto> {
    val seen = mutableSetOf<String>()
    val merged = mutableListOf<DocumentDto>()
    for (doc in primary + secondary) {
        if (seen.add(doc.id)) merged += doc
    }
    return merged
}

fun proofSuggestedFileName(proofId: String, version: Int, format: String): String {
    val ext = format.trim().lowercase().filter { it.isLetterOrDigit() }.ifBlank { "pdf" }
    val safeId = proofId.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
    return "proof-v$version-$safeId.$ext"
}

fun proofMimeType(format: String, headerMime: String? = null): String = when (format.trim().lowercase()) {
    "pdf" -> "application/pdf"
    "json" -> "application/json"
    "zip" -> "application/zip"
    else -> headerMime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
}

fun mimeTypeFromHeader(headerValue: String?): String? = headerValue
    ?.substringBefore(';')
    ?.trim()
    ?.takeIf { it.isNotBlank() }

fun documentMimeType(documentName: String, headerMime: String? = null): String {
    val cleanHeader = mimeTypeFromHeader(headerMime)
    if (cleanHeader != null && cleanHeader != "application/octet-stream") return cleanHeader
    return when (documentName.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "zip" -> "application/zip"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "csv" -> "text/csv"
        else -> cleanHeader ?: "application/octet-stream"
    }
}

fun documentSuggestedFileName(documentName: String, mimeType: String?): String {
    val clean = documentName.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
        .joinToString("")
        .trim('.', '_')
        .ifBlank { "document" }
    val dot = clean.lastIndexOf('.')
    if (dot in 1 until clean.lastIndex) return clean
    val ext = when (mimeType?.lowercase()) {
        "application/pdf" -> "pdf"
        "application/json" -> "json"
        "application/zip" -> "zip"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        else -> null
    }
    return if (ext != null) "$clean.$ext" else clean
}

sealed interface EvidenceReferenceTarget {
    val reference: String

    data class DocumentTarget(override val reference: String, val document: DocumentDto) : EvidenceReferenceTarget

    data class RecordTarget(
        override val reference: String,
        val recordId: String,
        val label: UiText,
    ) : EvidenceReferenceTarget

    data class MediaTarget(
        override val reference: String,
        val evidenceId: String,
        val activityId: String?,
        val isActivityEvidence: Boolean,
        val label: UiText,
        val sha256: String? = null,
        val mediaType: String? = null,
    ) : EvidenceReferenceTarget

    /** Hash, ledger ID or opaque token that has no downloadable endpoint here. */
    data class UnlinkedTarget(override val reference: String, val label: UiText) : EvidenceReferenceTarget
}

/** A media row is named by its kind; an unrecognised kind is the wire token, printed as sent. */
private fun mediaReferenceLabel(kind: String?, id: String?): UiText =
    when (kind?.trim()?.lowercase()) {
        "voice", "audio" -> UiText(R.string.ver_ref_voice_label, listOf(id.orEmpty().take(8)))
        "photo" -> UiText(R.string.ver_ref_photo_label, listOf(id.orEmpty().take(8)))
        else -> uiLiteral(
            "${kind.orEmpty().replaceFirstChar { c -> c.uppercaseChar() }} ${id.orEmpty().take(8)}…",
        )
    }

private val SHA256_HEX = Regex("^[0-9a-fA-F]{64}$")

fun resolveStageEvidenceReference(
    reference: String,
    documents: List<DocumentDto>,
    records: List<MonitoringRecordViewDto>,
    activityEvidence: List<ActivityEvidenceDto> = emptyList(),
): EvidenceReferenceTarget {
    val ref = reference.trim()
    documents.firstOrNull { it.id == ref || it.name == ref }?.let {
        return EvidenceReferenceTarget.DocumentTarget(ref, it)
    }
    records.firstOrNull { it.id == ref || it.clientId == ref }?.let { record ->
        val id = record.id ?: ref
        return EvidenceReferenceTarget.RecordTarget(
            ref, id, UiText(R.string.ver_ref_record_label, listOf(id.take(8))),
        )
    }
    activityEvidence.firstOrNull { it.id == ref }?.let { item ->
        return EvidenceReferenceTarget.MediaTarget(
            reference = ref,
            evidenceId = item.id,
            activityId = item.activityId,
            isActivityEvidence = true,
            label = mediaReferenceLabel(item.kind, item.id),
            sha256 = item.sha256,
            mediaType = item.mediaType,
        )
    }
    for (record in records) {
        val match = record.evidence.firstOrNull { it.id == ref }
        if (match != null) {
            val label = mediaReferenceLabel(match.kind, match.id)
            return EvidenceReferenceTarget.MediaTarget(ref, match.id, null, false, label, match.sha256, match.mediaType)
        }
    }
    val label = when {
        SHA256_HEX.matches(ref) -> UiText(R.string.ver_ref_hash_label, listOf(ref.take(12)))
        ref.isBlank() -> UiText(R.string.ver_ref_unavailable)
        else -> uiLiteral(ref.take(64))
    }
    return EvidenceReferenceTarget.UnlinkedTarget(ref, label)
}

data class ApiErrorDetails(
    val httpCode: Int?,
    val code: String?,
    val serverMessage: String?,
    val rawBody: String?,
) {
    val isStepUpError: Boolean
        get() {
            val codeText = code?.lowercase().orEmpty()
            val messageText = serverMessage?.lowercase().orEmpty()
            val bodyText = rawBody?.lowercase().orEmpty()
            return codeText.contains("step_up") || bodyText.contains("step_up") ||
                messageText.contains("password confirmation") || messageText.contains("recent confirmation")
        }
}

fun parseApiErrorBody(httpCode: Int?, body: String?): ApiErrorDetails {
    if (body.isNullOrBlank()) return ApiErrorDetails(httpCode, null, null, null)
    val trimmed = body.trim()
    if (!trimmed.startsWith("{")) {
        val plain = trimmed.takeIf { it.length <= 300 && !it.contains('<') }
        return ApiErrorDetails(httpCode, null, plain, trimmed.take(300))
    }
    return runCatching {
        val root = JsonParser.parseString(trimmed)
        if (!root.isJsonObject) return@runCatching ApiErrorDetails(httpCode, null, null, trimmed.take(300))
        val obj = root.asJsonObject
        var code = obj.stringField("code")
        var message: String? = null
        val errorElement = obj.get("error")
        when {
            errorElement != null && errorElement.isJsonObject -> {
                code = errorElement.asJsonObject.stringField("code") ?: code
                message = errorElement.asJsonObject.stringField("message")
            }
            errorElement != null && errorElement.isJsonPrimitive && errorElement.asJsonPrimitive.isString -> {
                message = errorElement.asString
            }
        }
        if (message.isNullOrBlank()) message = obj.stringField("message") ?: obj.stringField("detail")
        ApiErrorDetails(httpCode = httpCode, code = code, serverMessage = message?.takeIf { it.isNotBlank() }, rawBody = trimmed.take(300))
    }.getOrDefault(ApiErrorDetails(httpCode, null, null, trimmed.take(300)))
}

private val apiErrorDetailsCache =
    java.util.Collections.synchronizedMap(java.util.WeakHashMap<Throwable, ApiErrorDetails>())

fun Throwable.apiErrorDetails(): ApiErrorDetails {
    apiErrorDetailsCache[this]?.let { return it }
    val details = if (this is HttpException) {
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull()
        parseApiErrorBody(code(), body)
    } else {
        ApiErrorDetails(httpCode = null, code = null, serverMessage = message?.takeIf { it.isNotBlank() }, rawBody = null)
    }
    apiErrorDetailsCache[this] = details
    return details
}

/**
 * How a failed API call is explained: the sentences this app wrote name resources so a language switch
 * re-renders them, while a message the API included stays exactly as it arrived.
 */
fun formatApiErrorMessageText(details: ApiErrorDetails): UiText {
    val code = details.code?.lowercase().orEmpty()
    val serverMessage = details.serverMessage?.trim().orEmpty()
    return when {
        details.isStepUpError && serverMessage.isNotBlank() ->
            UiText(R.string.ver_err_step_up_detail, listOf(serverMessage))

        details.isStepUpError -> UiText(R.string.ver_err_step_up)
        code == "already_decided" || code == "already_decided_request" ->
            if (serverMessage.isNotBlank()) serverMessageWithStatus(details) else UiText(R.string.ver_err_already_decided)

        serverMessage.isNotBlank() -> serverMessageWithStatus(details)
        details.httpCode == 404 -> UiText(R.string.ver_err_not_found)
        details.httpCode != null -> UiText(R.string.ver_err_request_failed, listOf(details.httpCode))
        else -> details.rawBody?.let { uiLiteral(it) } ?: UiText(R.string.ver_err_incomplete)
    }
}

/** [formatApiErrorMessageText] for a throwable: an offline failure is the one case with no HTTP code. */
fun Throwable.verificationErrorMessageText(): UiText {
    if (this is IOException) return UiText(R.string.ver_err_no_connection)
    return formatApiErrorMessageText(apiErrorDetails())
}

/** The server's own sentence with this app's status suffix; no resource needed when there is no code. */
private fun serverMessageWithStatus(details: ApiErrorDetails): UiText {
    val message = details.serverMessage?.trim().orEmpty()
    val code = details.httpCode ?: return uiLiteral(message)
    return UiText(R.string.ver_err_server_http, listOf(message, code))
}
