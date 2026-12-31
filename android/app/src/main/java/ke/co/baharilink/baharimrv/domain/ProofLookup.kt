package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import com.google.gson.JsonElement
import java.util.Locale
import com.google.gson.JsonParser
import java.net.URI

private val SAFE_PROOF_ID = Regex("^[A-Za-z0-9._-]{1,128}$")
private val SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

/**
 * Extracts a proof identifier from a raw UUID/safe token, a public proof URL
 * (`/public/proofs/<id>`, `/proofs/<id>`, `/proof/<id>`), or a JSON QR payload
 * carrying `proofId`/`id`. Returns null for anything unsafe or malformed.
 */
fun parseProofReference(input: String?): String? = parseProofReference(input, depth = 0)

private fun parseProofReference(input: String?, depth: Int): String? {
    if (input == null || depth > 2) return null
    val trimmed = input.trim()
    if (trimmed.isEmpty() || trimmed.length > 2048) return null
    if (trimmed.any { it.isISOControl() }) return null

    if (trimmed.startsWith("{")) {
        val obj = runCatching { JsonParser.parseString(trimmed).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()
            ?: return null
        for (key in listOf("proofId", "proof_id", "id")) {
            val element = obj.get(key) ?: continue
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                parseProofReference(element.asString, depth + 1)?.let { return it }
            }
        }
        return null
    }

    val schemeMatch = SCHEME_PREFIX.find(trimmed)
    if (schemeMatch != null) {
        val scheme = trimmed.substringBefore(':').lowercase()
        if (scheme !in setOf("http", "https")) return null
    }

    if (trimmed.contains('/')) {
        val withoutFragment = trimmed.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?').trim()
        val segments = withoutQuery.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size < 2) return null
        val marker = segments[segments.lastIndex - 1].lowercase()
        if (marker !in setOf("proofs", "proof")) return null
        return segments.last().let(::sanitizeProofId)
    }

    if (schemeMatch != null) return null
    return sanitizeProofId(trimmed)
}

private fun sanitizeProofId(candidate: String): String? {
    if (!SAFE_PROOF_ID.matches(candidate)) return null
    if (candidate == "." || candidate == "..") return null
    return candidate
}

/**
 * Canonical QR payload for a proof. Prefers the public URL reported by the server,
 * and otherwise falls back to the API public-proof endpoint which round-trips
 * through [parseProofReference].
 */
fun proofQrContent(proofId: String, publicUrl: String?, apiBaseUrl: String): String {
    val cleanId = proofId.trim()
    val serverUrl = publicUrl?.trim().orEmpty()
    return when {
        serverUrl.startsWith("https://", ignoreCase = true) || serverUrl.startsWith("http://", ignoreCase = true) -> serverUrl
        serverUrl.startsWith("/") && apiBaseUrl.isNotBlank() -> runCatching {
            val uri = URI(apiBaseUrl.trim())
            "${uri.scheme}://${uri.rawAuthority}$serverUrl"
        }.getOrNull() ?: "${apiBaseUrl.trim().trimEnd('/')}$serverUrl"
        else -> "${apiBaseUrl.trim().trimEnd('/')}/api/v1/public/proofs/$cleanId"
    }
}

enum class HonestTone { POSITIVE, WARNING, ERROR, NEUTRAL }

/** Green is reserved for an explicit live integration — sandbox/unverified/unavailable never pass. */
fun integrationModeTone(mode: String?): HonestTone = when (mode?.trim()?.lowercase()) {
    "live" -> HonestTone.POSITIVE
    "sandbox", "unverified", "unavailable", "mock", "pending" -> HonestTone.WARNING
    else -> HonestTone.NEUTRAL
}

/**
 * The words an integration mode prints with. A mode the app does not know shows the token the server
 * sent, spaced out, because inventing a friendlier name for it would misreport the ledger.
 */
fun integrationModeText(mode: String?): UiText = when (mode?.trim()?.lowercase()) {
    null, "" -> UiText(R.string.proof_mode_not_reported)
    "sandbox" -> UiText(R.string.proof_mode_sandbox)
    "live" -> UiText(R.string.proof_mode_live)
    "unverified" -> UiText(R.string.proof_mode_unverified)
    "unavailable" -> UiText(R.string.home_value_unavailable)
    "mock" -> UiText(R.string.proof_mode_mock)
    else -> uiLiteral(mode.trim().replace('_', ' '))
}

fun verificationStatusTone(status: String?): HonestTone = when (status?.trim()?.lowercase()) {
    "valid", "passed", "verified", "true" -> HonestTone.POSITIVE
    "invalid", "failed", "false", "mismatch", "rejected" -> HonestTone.ERROR
    "pending", "unavailable", "unverified", "sandbox", "queued", "running" -> HonestTone.WARNING
    else -> HonestTone.NEUTRAL
}

data class VerificationCheckRow(
    val key: String,
    val label: UiText,
    val status: String,
    val detail: String?,
)

data class VerificationFieldRow(
    val label: String,
    val value: String,
    val tone: HonestTone,
)

/** Extracts the structured `checks` array produced by proof verification. */
fun parseVerificationChecks(element: JsonElement?): List<VerificationCheckRow> {
    if (element == null || !element.isJsonObject) return emptyList()
    val checks = element.asJsonObject.get("checks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    return checks.mapNotNull { item ->
        if (!item.isJsonObject) return@mapNotNull null
        val obj = item.asJsonObject
        val status = obj.stringField("status") ?: return@mapNotNull null
        val key = obj.stringField("key").orEmpty()
        val serverLabel = obj.stringField("label")
        val label = when {
            serverLabel != null -> uiLiteral(serverLabel)
            key.isNotBlank() -> uiLiteral(key)
            else -> UiText(R.string.proof_check_fallback)
        }
        VerificationCheckRow(key = key, label = label, status = status, detail = obj.stringField("detail"))
    }
}

/**
 * Top-level scalar fields (`overallStatus`, `verified`, `status`, `chainStatus`,
 * `commitmentMatch`, etc.) with human-readable labels and honest tones. Green only
 * appears for an explicit positive verification status/boolean.
 */
fun verificationScalarRows(element: JsonElement?): List<VerificationFieldRow> {
    if (element == null || !element.isJsonObject) return emptyList()
    val rows = mutableListOf<VerificationFieldRow>()
    for ((key, value) in element.asJsonObject.entrySet()) {
        if (value == null || value.isJsonNull || !value.isJsonPrimitive) continue
        val prim = value.asJsonPrimitive
        val rendered = if (prim.isBoolean) prim.asBoolean.toString() else prim.asString
        val tone = when {
            prim.isBoolean -> when (key.lowercase()) {
                "verified", "commitmentmatch", "valid", "match" -> if (prim.asBoolean) HonestTone.POSITIVE else HonestTone.ERROR
                else -> HonestTone.NEUTRAL
            }
            key.equals("overallStatus", ignoreCase = true) || key.equals("status", ignoreCase = true) ||
                key.equals("state", ignoreCase = true) || key.endsWith("Status", ignoreCase = true) ->
                verificationStatusTone(rendered)
            else -> HonestTone.NEUTRAL
        }
        rows += VerificationFieldRow(label = humanizeProofKey(key), value = rendered, tone = tone)
    }
    return rows
}

private fun humanizeProofKey(key: String): String {
    val spaced = key
        .replace('_', ' ')
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .trim()
    return spaced.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
}

internal fun com.google.gson.JsonObject.stringField(name: String): String? {
    val el = get(name) ?: return null
    if (!el.isJsonPrimitive || el.isJsonNull) return null
    return runCatching { el.asString }.getOrNull()
}
