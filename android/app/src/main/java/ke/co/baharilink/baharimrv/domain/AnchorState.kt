package ke.co.baharilink.baharimrv.domain

import androidx.annotation.StringRes
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.AnchorStatusDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceEventDto
import ke.co.baharilink.baharimrv.ui.UiText
import java.time.Instant
import java.time.OffsetDateTime

/**
 * The one word an anchor surface may show, derived only from what the server read back.
 *
 * The point of this type is what it refuses to do: it never upgrades a stored row state to a chain
 * claim. `status == "anchored"` on its own is the platform's bookkeeping; only [CONFIRMED] came from
 * a readback of the ledger, and an unrecognised or absent readback lands on [UNVERIFIED] rather than
 * on the friendly answer.
 */
enum class AnchorVerdict { CONFIRMED, NOT_ANCHORED, PENDING, FAILED, SANDBOX_ONLY, UNVERIFIED }

/**
 * `readback` is the server's own verdict: `confirmed`, `failed`, `not_anchored` or
 * `unavailable_in_sandbox`. Anything else — a blank field, a word this build does not know — is
 * reported as unverified rather than guessed, because an app that guesses here is the app that
 * tells a field worker a claim is on a ledger when it is not.
 */
fun anchorVerdict(status: AnchorStatusDto): AnchorVerdict = when (status.readback?.trim()?.lowercase()) {
    "confirmed" -> AnchorVerdict.CONFIRMED
    "not_anchored" -> AnchorVerdict.NOT_ANCHORED
    "failed" -> AnchorVerdict.FAILED
    "unavailable_in_sandbox" -> AnchorVerdict.SANDBOX_ONLY
    // No readback to lean on. A row the worker has not finished with is still only "pending";
    // anything else is stated as unknown.
    null, "" -> if (status.status.equals("pending", ignoreCase = true)) {
        AnchorVerdict.PENDING
    } else {
        AnchorVerdict.UNVERIFIED
    }
    else -> AnchorVerdict.UNVERIFIED
}

/**
 * A pending or failed row may be pushed again; an anchored one cannot, and the server refuses the
 * attempt. The flag is the server's own `canRetry`, never a client-side guess.
 */
fun anchorRetryOffered(status: AnchorStatusDto): Boolean = status.canRetry

/**
 * Whether a public explorer reference may be offered at all. An object id on a row is not a
 * confirmation, so the link appears only when the readback agreed the ledger holds it.
 */
fun anchorExplorerUsable(status: AnchorStatusDto): Boolean =
    anchorVerdict(status) == AnchorVerdict.CONFIRMED &&
        status.explorerUrl?.isNotBlank() == true &&
        status.objectId?.isNotBlank() == true

/**
 * Everything the anchor surface is allowed to say, assembled once from one readback. Kept as a value
 * so a screen cannot render half a verdict, and so a test can assert the whole statement at once.
 */
data class AnchorReadout(
    val verdict: AnchorVerdict,
    /** The platform's own row state — bookkeeping, never a claim that the ledger holds anything. */
    val rowStatus: String,
    val network: String?,
    val mode: String?,
    val attempts: Int,
    val lastError: String?,
    val confirmedAt: String?,
    val objectId: String?,
    val commitment: String?,
    val explorerUrl: String?,
    val revocation: String?,
    val canRetry: Boolean,
    val offerExplorer: Boolean,
)

fun AnchorStatusDto.toReadout(): AnchorReadout = AnchorReadout(
    verdict = anchorVerdict(this),
    rowStatus = status.trim(),
    network = network,
    mode = mode,
    attempts = attempts,
    lastError = lastError?.takeIf { it.isNotBlank() },
    confirmedAt = confirmedAt?.takeIf { it.isNotBlank() },
    objectId = objectId?.takeIf { it.isNotBlank() },
    commitment = commitment?.takeIf { it.isNotBlank() },
    explorerUrl = explorerUrl?.takeIf { it.isNotBlank() },
    revocation = revocation?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) },
    canRetry = anchorRetryOffered(this),
    offerExplorer = anchorExplorerUsable(this),
)

/**
 * How far a retraction reached. The frozen anchor object always still reads `revoked=false`, so
 * "unpublished" is the case a field worker has to be told plainly: this platform retracted the
 * claim and the ledger was never told about it.
 */
@StringRes
fun anchorRevocationLabelRes(revocation: String?): Int? = when (revocation?.trim()?.lowercase()) {
    "published" -> R.string.anchor_revocation_published
    "unpublished" -> R.string.anchor_revocation_unpublished
    else -> null
}

@StringRes
fun anchorVerdictLabelRes(verdict: AnchorVerdict): Int = when (verdict) {
    AnchorVerdict.CONFIRMED -> R.string.anchor_verdict_confirmed
    AnchorVerdict.NOT_ANCHORED -> R.string.anchor_verdict_not_anchored
    AnchorVerdict.PENDING -> R.string.anchor_verdict_pending
    AnchorVerdict.FAILED -> R.string.anchor_verdict_failed
    AnchorVerdict.SANDBOX_ONLY -> R.string.anchor_verdict_sandbox
    AnchorVerdict.UNVERIFIED -> R.string.anchor_verdict_unverified
}

/**
 * The explanation under the verdict. Each line names the network the answer came from, because a
 * sandbox reading and a testnet reading must not look the same on the same handset.
 */
@StringRes
fun anchorVerdictNoteRes(verdict: AnchorVerdict): Int = when (verdict) {
    AnchorVerdict.CONFIRMED -> R.string.anchor_note_confirmed
    AnchorVerdict.NOT_ANCHORED -> R.string.anchor_note_not_anchored
    AnchorVerdict.PENDING -> R.string.anchor_note_pending
    AnchorVerdict.FAILED -> R.string.anchor_note_failed
    AnchorVerdict.SANDBOX_ONLY -> R.string.anchor_note_sandbox
    AnchorVerdict.UNVERIFIED -> R.string.anchor_note_unverified
}

/**
 * What an anchor surface may state about one activity, in exactly one of four shapes.
 *
 * [NoClaim] and [Unavailable] are deliberately not collapsed into each other, and neither is
 * [Unknown]: an activity that has never published a claim, an activity whose ledger row the server
 * could not read, and an activity whose readback this build does not recognise are three different
 * answers to a field worker, and merging any of them would let the surface imply a chain state it
 * never received.
 */
sealed interface AnchorSurface {
    data object Loading : AnchorSurface

    /** The activity has no achievement claim on the provenance timeline, so there is nothing to read. */
    data object NoClaim : AnchorSurface

    /** The event id or the status call failed. Names nothing about the chain. */
    data class Unavailable(val text: UiText) : AnchorSurface

    /** A real readback. The verdict inside it is the server's word, not this device's. */
    data class Read(val readout: AnchorReadout) : AnchorSurface
}

/**
 * The claim types this platform publishes to the ledger: a manager's completion claim and a
 * verifier's decision. `evidence_submitted` and `retired` rows are anchored the same way, but the
 * activity surface reports the achievement claim, which is what a field worker is asking about.
 */
private val ANCHOR_CLAIM_TYPES = setOf("achieved_unverified", "achievement_verified")

/**
 * Which provenance event an activity's anchor state should be read from. `GET
 * /api/v1/anchors/{id}/status` takes an event id, and a re-anchored activity has more than one
 * claim, so this picks the newest achievement version — the same row `RetryAnchor` works on.
 *
 * Null means the activity has published no achievement claim, which the surface reports as
 * "never claimed" rather than as a failed lookup. Falling back to the newest event of any type is
 * not done on purpose: an `evidence_submitted` row is anchored too, and reading its status would
 * put an evidence anchor under a heading that says achievement claim.
 */
fun anchorEventId(events: List<ProvenanceEventDto>): String? {
    var best: ProvenanceEventDto? = null
    for (event in events) {
        if (event.type !in ANCHOR_CLAIM_TYPES) continue
        val current = best
        if (current == null || isNewerClaim(event, current)) best = event
    }
    return best?.id
}

/** Versions order first; the timestamp only breaks a tie between two rows claiming the same version. */
private fun isNewerClaim(candidate: ProvenanceEventDto, current: ProvenanceEventDto): Boolean {
    if (candidate.version != current.version) return candidate.version > current.version
    return candidate.epochMsOrNull().orEpochFloor() > current.epochMsOrNull().orEpochFloor()
}

private fun Long?.orEpochFloor(): Long = this ?: Long.MIN_VALUE

private fun ProvenanceEventDto.epochMsOrNull(): Long? {
    if (timestamp.isBlank()) return null
    return runCatching { OffsetDateTime.parse(timestamp.trim()).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(timestamp.trim()).toEpochMilli() }.getOrNull()
}
