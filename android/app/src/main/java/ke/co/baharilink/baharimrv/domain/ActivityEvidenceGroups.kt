package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import java.util.Locale

/**
 * One evidence file this handset still holds for an activity and has not managed to publish.
 *
 * Deliberately metadata-only: a path, a hash and a size. Readable bytes never leave the media
 * directory this app already owns, so grouping the queue cannot copy an offline capture into a
 * second location on a shared field phone.
 */
data class QueuedEvidenceRow(
    val evidenceClientId: String,
    val recordClientId: String,
    val kind: String,
    val mimeType: String,
    val sha256: String,
    val sizeBytes: Long,
    val capturedAtEpochMs: Long,
    val uploadState: String,
)

/**
 * The two evidence lists for one activity, kept apart because they mean different things: the
 * server's rows are published and hash-checked, the device's rows are still local and can be
 * lost with the handset.
 *
 * [serverHashes] carries the hashes the server published. A queue row whose own declared SHA-256 is
 * in that set is an upload the server took but the local row was never told about, so the surface
 * can say "the server already holds this file" instead of showing two counts that add up to nothing.
 */
data class ActivityEvidenceGroups(
    val server: List<ActivityEvidenceDto> = emptyList(),
    val queued: List<QueuedEvidenceRow> = emptyList(),
    val serverHashes: Set<String> = emptySet(),
) {
    val serverCount: Int get() = server.size
    val queuedCount: Int get() = queued.size
    val notYetUploadedCount: Int get() = queued.count { !it.isAlreadyOnServer(serverHashes) }
}

/** True when this device still holds a file the server has published under the same hash. */
fun QueuedEvidenceRow.isAlreadyOnServer(serverHashes: Set<String>): Boolean =
    sha256.isNotBlank() && sha256.lowercase(Locale.ROOT) in serverHashes

fun groupActivityEvidence(
    server: List<ActivityEvidenceDto>,
    queued: List<QueuedEvidenceRow>,
): ActivityEvidenceGroups {
    // Only a real hash links the two lists. A blank sha256 is an unfinished local manifest, and
    // matching on it would fold every such row into one bucket.
    return ActivityEvidenceGroups(
        server = server,
        queued = queued,
        serverHashes = server
            .mapNotNull { it.sha256.trim().takeIf { hash -> hash.isNotBlank() }?.lowercase(Locale.ROOT) }
            .toHashSet(),
    )
}
