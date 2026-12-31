package ke.co.baharilink.baharimrv.ui.verification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.FigureCell
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.SelectChip
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone

/** Digit-aligned figures so counts and timestamps line down the column. Presentation only. */
private val Tabular = TextStyle(fontFeatureSettings = "tnum")

/**
 * The Independent Verifier's own surface: the requests the server has assigned to this account and
 * nothing else. `GET /api/v1/verification-requests` already filters on `verifier_id = caller` and
 * `status IN ('requested','in_review')`, so this screen adds no rows of its own and cannot make a
 * pending request look settled — each row carries its request status and, separately, what the server
 * counts say about whether its evidence is complete enough to decide.
 */
@Composable
fun VerifierQueueScreen(
    onOpenActivity: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: VerifierQueueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(QueueFilter.All) }
    val items = state.items
    val counts = remember(items) { queueCounts(items) }
    val rows = remember(items, filter) { visibleQueue(items, filter) }
    val error = state.error

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.queue_title),
                subtitle = stringResource(R.string.queue_subtitle),
                onBack = onBack,
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.queue_cd_reload))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.loading && !state.hasLoadedOnce) {
                item(key = "loading") { LoadingState(stringResource(R.string.queue_loading)) }
                return@LazyColumn
            }

            item(key = "summary") {
                QueueSummary(counts = counts, loadedAt = state.loadedAt, stale = error != null)
            }

            if (error != null) {
                item(key = "error") { ErrorState(error, viewModel::refresh) }
            }

            if (items.isNotEmpty()) {
                item(key = "filters") { QueueFilters(counts = counts, selected = filter, onSelect = { filter = it }) }
            }

            when {
                // Nothing came back at all: the honest empty queue, never a placeholder row.
                items.isEmpty() && error == null -> item(key = "empty") {
                    EmptyState(
                        stringResource(R.string.queue_empty_title),
                        stringResource(R.string.queue_empty_detail),
                    )
                }

                // A failed read with no cached rows: the error card above is the whole story.
                items.isEmpty() -> Unit

                rows.isEmpty() -> item(key = "filtered-empty") {
                    EmptyState(
                        stringResource(R.string.queue_filtered_empty_title),
                        stringResource(R.string.queue_filtered_empty_detail, counts.total),
                        actionLabel = stringResource(R.string.queue_action_show_all),
                        onAction = { filter = QueueFilter.All },
                    )
                }

                else -> item(key = "queue") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GroupHeading(
                            if (filter == QueueFilter.All) {
                                stringResource(R.string.queue_group_open, groupedCount(counts.total))
                            } else {
                                queueFilterLabel(filter).resolve()
                            },
                        )
                        GroupSheet {
                            rows.forEachIndexed { index, queueItem ->
                                VerifierQueueRow(
                                    item = queueItem,
                                    divider = index > 0,
                                    onOpen = { onOpenActivity(queueItem.activityId) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Three figures with a stated source each. They count the response, not the world: no row is credited
 * as verified here, and a zero is shown as a muted zero rather than an emerald one.
 */
@Composable
private fun QueueSummary(counts: QueueCounts, loadedAt: String?, stale: Boolean) {
    GroupSheet {
        Row(Modifier.fillMaxWidth()) {
            FigureCell(
                label = stringResource(R.string.queue_fig_assigned),
                value = groupedCount(counts.total),
                source = stringResource(R.string.queue_src_assigned),
                absent = counts.total == 0,
                modifier = Modifier.weight(1f).padding(14.dp),
            )
            FigureCell(
                label = stringResource(R.string.queue_status_blocked),
                value = groupedCount(counts.blocked),
                source = stringResource(R.string.queue_src_blocked),
                absent = counts.blocked == 0,
                modifier = Modifier.weight(1f).padding(14.dp),
            )
            FigureCell(
                label = stringResource(R.string.queue_fig_no_files),
                value = groupedCount(counts.limited),
                source = stringResource(R.string.queue_src_limited),
                absent = counts.limited == 0,
                modifier = Modifier.weight(1f).padding(14.dp),
            )
        }
        Column(Modifier.fillMaxWidth().sheetRow()) {
            Text(
                queueSummaryLines(counts).map { it.resolve() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = when {
                    loadedAt == null -> stringResource(R.string.queue_not_loaded)
                    stale -> stringResource(R.string.queue_last_read_stale, formatInstant(loadedAt))
                    else -> stringResource(R.string.queue_last_read_fresh, formatInstant(loadedAt))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QueueFilters(counts: QueueCounts, selected: QueueFilter, onSelect: (QueueFilter) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QueueFilter.entries.forEach { entry ->
            val tally = when (entry) {
                QueueFilter.All -> counts.total
                QueueFilter.Blocked -> counts.blocked
                QueueFilter.Decidable -> counts.limited + counts.ready
            }
            SelectChip(
                label = stringResource(R.string.queue_filter_tally, queueFilterLabel(entry).resolve(), tally),
                selected = selected == entry,
                onClick = { onSelect(entry) },
            )
        }
    }
}

/**
 * One assigned request. The blocker line sits directly under the project name so a row cannot be read as
 * ready while its monitor attestations are unsigned or its records are missing.
 */
@Composable
private fun VerifierQueueRow(item: QueueItemDto, divider: Boolean, onOpen: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                item.projectName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusChip(item.status, tone = queueStatusTone(item.status))
        }
        Text(
            stringResource(R.string.queue_row_activity, item.activityId),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            queueReferenceLine(item).resolve(),
            style = MaterialTheme.typography.bodySmall.merge(Tabular),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            queueRequestedLine(item).resolve(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        queueUnsignedLine(item)?.let { line ->
            Text(
                line.resolve(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Request status colour. `stateTone` covers REQUESTED and IN_REVIEW as warning tones, which is what the
 * honest-state rule needs here; it has no entry for "approved", which would otherwise render in the same
 * neutral grey as an unknown value. Handled locally rather than editing the shared mapping for every
 * screen — reported for a separate decision.
 */
@Composable
private fun queueStatusTone(status: String): ChipTone = when (status.uppercase()) {
    "APPROVED" -> ChipTone.POSITIVE
    else -> stateTone(status)
}
