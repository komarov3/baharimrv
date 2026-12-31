package ke.co.baharilink.baharimrv.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.NotificationDto
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.BahariIconBackground
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.IconBackgroundColor
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.resolve

private val Tabular = TextStyle(fontFeatureSettings = "tnum")

/**
 * The user's own alerts, as the notification service stored them. `GET /api/v1/notifications` already
 * filters to this account and orders newest first, so this screen adds no rows, no filter and no
 * ordering of its own.
 *
 * The server's title and body are prose it wrote in English and are shown verbatim — rewriting them
 * here would claim a fact this client did not observe. What this app owns is the kind label, the
 * timestamp, and which rows still need acknowledging.
 */
@Composable
fun NotificationsScreen(
    onBack: (() -> Unit)? = null,
    onOpenActivity: (String) -> Unit = {},
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.notif_title),
                subtitle = feedSubtitle(state.unread, state.items.size, state.hasLoadedOnce).resolve(),
                onBack = onBack,
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.notif_cd_reload))
                    }
                    if (state.hasUnread) {
                        TextButton(
                            onClick = viewModel::markAllRead,
                            enabled = !state.markingAll && !state.loading,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                if (state.markingAll) stringResource(R.string.notif_working_marking_all)
                                else stringResource(R.string.notif_action_mark_all),
                            )
                        }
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
                item(key = "loading") { LoadingState(stringResource(R.string.notif_loading)) }
                return@LazyColumn
            }

            // A failed read keeps whatever arrived last time on screen, labelled stale by the subtitle.
            state.error?.let { error -> item(key = "error") { ErrorState(error, viewModel::refresh) } }

            if (state.items.isEmpty() && state.error == null) {
                item(key = "empty") {
                    EmptyState(
                        stringResource(R.string.notif_empty_title),
                        stringResource(R.string.notif_empty_detail),
                    )
                }
                return@LazyColumn
            }

            if (state.items.isNotEmpty()) {
                item(key = "feed") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GroupHeading(
                            stringResource(R.string.notif_group_feed, groupThousands(state.items.size.toString())),
                        )
                        GroupSheet {
                            state.items.forEachIndexed { index, item ->
                                NotificationRow(
                                    item = item,
                                    divider = index > 0,
                                    working = state.markingId == item.id,
                                    onClick = {
                                        viewModel.markRead(item)
                                        notificationActivityId(item)?.let(onOpenActivity)
                                    },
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
 * One alert. The whole row is the control: it acknowledges the row and, when the server named an
 * activity in `data`, opens it. Read state is carried both as ink and as the row's state description,
 * so TalkBack says "unread" with the text rather than leaving the dot unspoken.
 */
@Composable
private fun NotificationRow(item: NotificationDto, divider: Boolean, working: Boolean, onClick: () -> Unit) {
    val presentation = notificationPresentation(item)
    val rowState = rowStateDescription(item.isRead).resolve()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .sheetRow(divider)
            .semantics(mergeDescendants = true) { stateDescription = rowState },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BahariIconBackground(color = IconBackgroundColor.DEFAULT) {
                Icon(
                    painter = painterResource(presentation.iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            when {
                working -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                !item.isRead -> UnreadDot()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusChip(presentation.label.resolve(), tone = presentation.tone)
            Text(
                formatInstant(item.createdAt),
                style = MaterialTheme.typography.labelSmall.merge(Tabular),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            item.body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The unread marker. Deliberately not an image: the row already says "unread" to a screen reader. */
@Composable
private fun UnreadDot() {
    Box(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
    )
}
