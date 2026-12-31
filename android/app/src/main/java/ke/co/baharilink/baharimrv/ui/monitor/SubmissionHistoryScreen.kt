package ke.co.baharilink.baharimrv.ui.monitor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.sheetRow

/**
 * The queue sentence shown on the capture screen and on this one. Kept as one function so the two
 * surfaces can never drift apart on what a row count means. Each bucket is named copy because this
 * mapper runs outside composition; the surfaces resolve and join it with [resolveJoined].
 */
internal fun queueCountsLine(
    pendingCount: Int,
    pendingEvidenceCount: Int,
    conflictCount: Int,
    failedCount: Int,
    failedEvidenceCount: Int,
): List<UiText> = listOfNotNull(
    pendingCount.takeIf { it > 0 }?.let { UiText(R.string.mon_queue_queued, listOf(it)) },
    pendingEvidenceCount.takeIf { it > 0 }?.let { UiText(R.string.mon_queue_uploads_pending, listOf(it)) },
    conflictCount.takeIf { it > 0 }?.let { UiText(R.string.mon_queue_conflicts, listOf(it)) },
    failedCount.takeIf { it > 0 }?.let { UiText(R.string.mon_queue_failed, listOf(it)) },
    failedEvidenceCount.takeIf { it > 0 }?.let { UiText(R.string.mon_queue_uploads_failed, listOf(it)) },
).takeIf { it.isNotEmpty() } ?: listOf(UiText(R.string.mon_queue_empty))

/**
 * Resolves named copy inside composition and joins it with the same separator the queue sentence
 * has always used. A plain loop, not a transform lambda, because the strings are read from the
 * locale the activity was created with — so switching language re-renders every line.
 */
@Composable
internal fun List<UiText>.resolveJoined(separator: String = " · "): String {
    var line = ""
    for (item in this) {
        val part = stringResource(item.id, *item.args.toTypedArray())
        line = if (line.isEmpty()) part else line + separator + part
    }
    return line
}

/**
 * Grouped by what the reader can do about a row, keeping the repository's createdAtEpochMs DESC
 * order inside each group. Every record lands in exactly one bucket.
 */
internal fun bucketQueue(
    records: List<MonitoringWithEvidence>,
): Triple<List<MonitoringWithEvidence>, List<MonitoringWithEvidence>, List<MonitoringWithEvidence>> {
    val actionable = ArrayList<MonitoringWithEvidence>()
    val conflicted = ArrayList<MonitoringWithEvidence>()
    val settled = ArrayList<MonitoringWithEvidence>()
    records.forEach { row ->
        when (row.record.syncState) {
            SyncState.SYNC_CONFLICT -> conflicted += row
            SyncState.ON_DEVICE, SyncState.SYNC_FAILED, SyncState.VERIFICATION_FAILED -> actionable += row
            else -> settled += row
        }
    }
    return Triple(actionable, conflicted, settled)
}

/**
 * The device's own outbox. Nothing here is a server view: a record only appears once it is written
 * locally, and the action set on each row is exactly the one the capture screen offered.
 */
@Composable
fun SubmissionHistoryScreen(
    onBack: () -> Unit,
    viewModel: MonitorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val counts = queueCountsLine(
        state.pendingCount,
        state.pendingEvidenceCount,
        state.conflictCount,
        state.failedCount,
        state.failedEvidenceCount,
    ).resolveJoined()
    val buckets = remember(state.records) { bucketQueue(state.records) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.mon_history_screen_title),
                subtitle = stringResource(R.string.mon_history_screen_subtitle, state.records.size),
                onBack = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
        ) {
            item(key = "queue-header") {
                GroupSheet {
                    Column(modifier = Modifier.fillMaxWidth().sheetRow(divider = false)) {
                        MicroLabel(stringResource(R.string.mon_history_queue_label, state.records.size))
                        Text(
                            counts,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (state.records.isEmpty()) {
                item(key = "empty") {
                    GroupSheet {
                        Text(
                            stringResource(R.string.mon_history_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.sheetRow(divider = false),
                        )
                    }
                }
            } else {
                if (buckets.first.isNotEmpty()) {
                    item(key = "actionable") {
                        Column(Modifier.fillMaxWidth()) {
                            GroupHeading(stringResource(R.string.mon_history_needs_action, buckets.first.size))
                            GroupSheet {
                                buckets.first.forEachIndexed { index, row ->
                                    QueuedRecordRow(row, viewModel, state.availablePlots, divider = index > 0)
                                }
                            }
                        }
                    }
                }
                // The string resource id is the lazy key, so switching language never re-keys a row.
                listOf(R.string.mon_history_group_conflict to buckets.second, R.string.mon_history_group_settled to buckets.third)
                    .filter { it.second.isNotEmpty() }
                    .forEach { (titleRes, rows) ->
                        item(key = titleRes) {
                            Column(Modifier.fillMaxWidth()) {
                                GroupHeading(stringResource(titleRes), modifier = Modifier.padding(top = 4.dp))
                                GroupSheet {
                                    rows.forEachIndexed { index, row ->
                                        QueuedRecordRow(row, viewModel, state.availablePlots, divider = index > 0)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
