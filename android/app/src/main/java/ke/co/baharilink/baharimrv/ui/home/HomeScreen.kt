package ke.co.baharilink.baharimrv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.data.remote.AlertDto
import ke.co.baharilink.baharimrv.data.remote.DashboardDto
import ke.co.baharilink.baharimrv.data.remote.MetricDto
import ke.co.baharilink.baharimrv.data.remote.NdviChangeDto
import ke.co.baharilink.baharimrv.data.remote.NdviDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.WalletDto
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.FigureCell
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.MapAttribution
import ke.co.baharilink.baharimrv.ui.components.NavyLedgerCard
import ke.co.baharilink.baharimrv.ui.components.SectionHeader
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatAmount
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.hairlineTop
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.notifications.homeBellDescription
import ke.co.baharilink.baharimrv.ui.notifications.homeUnreadBadge
import ke.co.baharilink.baharimrv.ui.satellite.PlotMarker
import ke.co.baharilink.baharimrv.ui.satellite.ndviPlotMarker
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polygon

/** Fixed ink for the navy certificate treatment, matching the Wallet and Credits surfaces. */
/** Matches the ledger primitives in Common.kt, which keep their own copy private. */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

private val NavyEmerald = Color(0xFF71DBB9)
private val NavyMuted = Color(0xFFB4C9DA)
private val NavyLine = Color(0xFF2A4356)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onFieldVisit: () -> Unit,
    onVerification: () -> Unit,
    onProjects: () -> Unit,
    onPlanting: (String) -> Unit,
    onSatellite: (String) -> Unit,
    onNotifications: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dashboardState = state.dashboard
    var showAlerts by remember { mutableStateOf(false) }
    val dashboard = (dashboardState as? LoadState.Success)?.data
    // A dashboard that is still loading or failed has no name of its own, but the selected
    // project does: take it from the authorized list so the destination keeps its title on
    // screen instead of collapsing back into the picker.
    val projectName = dashboard?.project?.name
        ?: (state.projects as? LoadState.Success)?.data?.rows
            ?.firstOrNull { it.id == state.projectId }
            ?.name

    // The feed is account-wide, so its badge is re-read whenever the dashboard is looked at again —
    // including on the way back from the feed, where rows may just have been acknowledged.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshUnreadNotifications()
        onPauseOrDispose { }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        BahariAppBar(
            // No project resolved yet still needs the bar: it is where the alert feed is entered.
            title = projectName ?: stringResource(R.string.app_name),
            subtitle = dashboard?.let { stringResource(R.string.home_bar_subtitle_sites, it.project.siteCount) },
            actions = {
                NotificationsBell(unread = state.unreadNotifications, onOpen = onNotifications)
                if (dashboard != null) {
                    TextButton(onClick = viewModel::chooseProject, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.home_action_change)) }
                    IconButton(onClick = { showAlerts = true }) {
                        // Outlined, and no count: the filled bell to its left is the account alert feed.
                        // Two identical bells in one bar read as one control that does two things.
                        Icon(Icons.Outlined.Notifications, contentDescription = stringResource(R.string.home_cd_open_alerts))
                    }
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.choosing || dashboard == null) {
                item { ProjectPicker(state = state, viewModel = viewModel, onCreateProject = onProjects) }
            } else {
                item {
                    DashboardContent(
                        dashboard = dashboard,
                        satelliteChange = state.satelliteChange,
                        wallet = state.wallet,
                        onRetryWallet = viewModel::loadWallet,
                        onFieldVisit = onFieldVisit,
                        onVerification = onVerification,
                        onProjects = onProjects,
                        onPlanting = onPlanting,
                        onSatellite = onSatellite,
                    )
                }
            }
        }
    }

    if (state.choosing && dashboardState is LoadState.Success) {
        ModalBottomSheet(onDismissRequest = viewModel::cancelChoosing) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { ProjectPicker(state = state, viewModel = viewModel, onCreateProject = onProjects) }
            }
        }
    }

    if (showAlerts && dashboardState is LoadState.Success) {
        ModalBottomSheet(onDismissRequest = { showAlerts = false }) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContextHeader(stringResource(R.string.home_alerts_sheet_title), stringResource(R.string.home_alerts_sheet_subtitle))
                AlertList(dashboardState.data.alerts)
            }
        }
    }
}

/**
 * The alert feed's entry point. The count is drawn as ink over the glyph, which a screen reader
 * cannot read, so the number lives in the button's own description instead and the drawn text is
 * cleared from the node to avoid saying it twice. No badge at zero: a bell that announces "0 unread"
 * is a claim, not a cue.
 */
@Composable
private fun NotificationsBell(unread: Int, onOpen: () -> Unit) {
    val bellDescription = homeBellDescription(unread).resolve()
    IconButton(
        onClick = onOpen,
        modifier = Modifier.semantics { contentDescription = bellDescription },
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(painterResource(R.drawable.ic_bell), contentDescription = null)
            homeUnreadBadge(unread)?.let { label ->
                Text(
                    label.resolve(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onError,
                    maxLines = 1,
                    modifier = Modifier
                        .clearAndSetSemantics { }
                        .offset(x = 3.dp, y = (-3).dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.error)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun ProjectPicker(state: HomeUiState, viewModel: HomeViewModel, onCreateProject: () -> Unit) {
    LedgerCard {
        Text(stringResource(R.string.home_picker_title), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.home_picker_body),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = state.projectId,
            onValueChange = viewModel::updateProjectId,
            label = { Text(stringResource(R.string.home_field_project_id)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = viewModel::load, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.home_action_load_by_id)) }
            OutlinedButton(onClick = viewModel::loadProjects, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.home_action_refresh_list)) }
        }
    }
    when (val projects = state.projects) {
        LoadState.Loading -> LoadingState(stringResource(R.string.home_loading_projects))
        is LoadState.Error -> ErrorState(projects.text, viewModel::loadProjects)
        is LoadState.Success -> {
            if (projects.data.rows.isEmpty()) {
                EmptyState(stringResource(R.string.home_empty_no_projects), stringResource(R.string.home_empty_no_projects_body))
                if (state.canCreateProjects) {
                    Button(onClick = onCreateProject, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.home_action_create_first_project)) }
                }
            } else {
                SectionHeader(stringResource(R.string.home_section_authorized_projects))
                projects.data.summary?.let { summary ->
                    GroupSheet {
                        SheetDefRow(stringResource(R.string.onboarding_step_project_eyebrow), summary.total.toString(), divider = false)
                        SheetDefRow(stringResource(R.string.home_summary_active), summary.active.toString())
                        SheetDefRow(stringResource(R.string.home_summary_awaiting_verification), summary.pendingVerification.toString())
                        SheetDefRow(stringResource(R.string.home_summary_achieved_unverified), summary.achievedUnverified.toString())
                    }
                }
                if (projects.data.rows.isNotEmpty()) {
                    GroupSheet {
                        projects.data.rows.forEachIndexed { index, row ->
                            ProjectRow(row, divider = index > 0) { viewModel.selectProject(row.id) }
                        }
                    }
                }
            }
        }
        null -> Unit
    }
    if (state.dashboard is LoadState.Loading) LoadingState(stringResource(R.string.home_loading_dashboard))
    if (state.dashboard is LoadState.Error) ErrorState(state.dashboard.text, viewModel::load)
}

@Composable
private fun ProjectRow(row: ProjectRowDto, divider: Boolean, onSelect: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sheetRow(divider)
            .clickable(onClick = onSelect),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            StatusChip(row.status, tone = stateTone(row.status))
        }
        Text(
            listOfNotNull(row.communityGroup, row.site, row.species, row.activityType).joinToString(" · ")
                .ifBlank { stringResource(R.string.home_row_no_site_detail) },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.verificationState?.let { StatusChip(it, tone = stateTone(it)) }
            if (row.proofAvailable) StatusChip(stringResource(R.string.home_chip_proof_available), tone = ChipTone.POSITIVE)
        }
        row.integrationNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun DashboardContent(
    dashboard: DashboardDto,
    satelliteChange: LoadState<NdviChangeDto?>,
    wallet: LoadState<WalletDto>?,
    onRetryWallet: () -> Unit,
    onFieldVisit: () -> Unit,
    onVerification: () -> Unit,
    onProjects: () -> Unit,
    onPlanting: (String) -> Unit,
    onSatellite: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SatelliteHeadline(
            change = (satelliteChange as? LoadState.Success)?.data,
            legacyNdvi = dashboard.ndvi,
            onOpenSatellite = { onSatellite(dashboard.project.id) },
        )
        ProjectMap(dashboard.plots)

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupHeading(stringResource(R.string.home_group_metrics))
            if (dashboard.metrics.isEmpty()) {
                EmptyState(stringResource(R.string.home_empty_metrics), stringResource(R.string.home_empty_metrics_body))
            } else {
                MetricsLedger(dashboard.metrics.take(4))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupHeading(stringResource(R.string.home_group_project_wallet))
            WalletSummary(wallet, onRetryWallet)
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupHeading(stringResource(R.string.home_group_alerts_next_actions))
            AlertList(dashboard.alerts)
        }

        // One action block instead of two side-by-side rows. Same four labels, same four
        // callbacks, same order — onPlanting/onSatellite still receive the project id even
        // though the shell currently routes from its own selection.
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onFieldVisit, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.home_action_field_visit)) }
            OutlinedButton(onClick = onVerification, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.home_action_reports)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onPlanting(dashboard.project.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.onboarding_action_planting)) }
                OutlinedButton(onClick = { onSatellite(dashboard.project.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.home_action_satellite)) }
            }
        }

        Disclosure(
            title = stringResource(R.string.home_disclosure_title),
            // Readable without a tap: the ledger mode is what a reviewer needs before
            // trusting the wallet figure above it.
            subtitle = stringResource(R.string.home_disclosure_integration, chainNetworkLabel(dashboard.chainMode)),
        ) {
            dashboard.metrics.drop(4).forEach { metric -> MetricCard(metric, Modifier.fillMaxWidth()) }
            val provenance = listOfNotNull(
                dashboard.project.methodology?.let { stringResource(R.string.home_provenance_methodology) to it },
                dashboard.project.methodologyPeriod?.let { stringResource(R.string.home_provenance_methodology_period) to it },
            )
            if (provenance.isNotEmpty()) {
                GroupSheet {
                    provenance.forEachIndexed { index, (label, value) ->
                        SheetDefRow(label, value, divider = index > 0)
                    }
                }
            }
            OutlinedButton(onClick = onProjects, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.home_action_manage_projects)) }
        }
    }
}

/**
 * The frame's `.ledger`: two 14 dp cells split from one bordered container, so a pair of
 * metrics reads as a table rather than as two cards. Labels, value strings and the status
 * line stay as the previous compact cards had them; only the container and the digit
 * grouping change.
 */
@Composable
private fun MetricsLedger(metrics: List<MetricDto>) {
    val shape = MaterialTheme.shapes.medium
    metrics.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        ) {
            pair.forEachIndexed { index, metric ->
                if (index > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                FigureCell(
                    label = metric.label,
                    value = listOfNotNull(groupThousands(metric.value), metric.unit).joinToString(" "),
                    source = metric.status ?: "—",
                    modifier = Modifier.weight(1f).padding(14.dp),
                )
            }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun WalletSummary(wallet: LoadState<WalletDto>?, onRetry: () -> Unit) {
    NavyLedgerCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.home_wallet_kicker),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = NavyEmerald,
                modifier = Modifier.weight(1f),
            )
            if (wallet is LoadState.Success) StatusChip(chainNetworkLabel(wallet.data.mode), tone = stateTone(wallet.data.mode))
        }
        when (wallet) {
            LoadState.Loading -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.home_wallet_loading), style = MaterialTheme.typography.bodySmall)
            }
            is LoadState.Error -> {
                Text(stringResource(R.string.home_wallet_unavailable), style = MaterialTheme.typography.titleSmall)
                Text(wallet.text.resolve(), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRetry, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.home_wallet_retry)) }
            }
            is LoadState.Success -> {
                val data = wallet.data
                NavyAmountRow(stringResource(R.string.home_wallet_tourism), formatAmount(data.balances.tourismContributions))
                NavyAmountRow(stringResource(R.string.home_wallet_carbon), formatAmount(data.balances.carbonCreditSales))
                val communityLabel = data.revenueRule?.communityPercent?.let {
                    stringResource(R.string.home_wallet_community_share_pct, it)
                } ?: stringResource(R.string.home_wallet_community_share)
                NavyAmountRow(communityLabel, formatAmount(data.balances.communityShare))
                Text(
                    stringResource(R.string.home_wallet_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = NavyMuted,
                    modifier = Modifier.hairlineTop(NavyLine).padding(top = 12.dp),
                )
            }
            null -> Text(stringResource(R.string.home_wallet_absent), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** A server-reported amount on navy: label left, tabular figure right, no local maths. */
@Composable
private fun NavyAmountRow(label: String, amount: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NavyMuted, modifier = Modifier.weight(1f))
        Text(
            amount,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.SemiBold,
            color = if (amount == stringResource(R.string.home_value_unavailable)) NavyMuted else NavyEmerald,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AlertList(alerts: List<AlertDto>) {
    if (alerts.isEmpty()) {
        Text(stringResource(R.string.home_alerts_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        GroupSheet {
            alerts.forEachIndexed { index, alert -> AlertRow(alert, divider = index > 0) }
        }
    }
}

/** Severity dot, title, omitted detail, raw severity chip — all four stay on the row. */
@Composable
private fun AlertRow(alert: AlertDto, divider: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Default.Circle,
            contentDescription = null,
            modifier = Modifier.size(10.dp).align(Alignment.CenterVertically),
            tint = when (alert.severity.uppercase()) {
                "ERROR", "CRITICAL" -> MaterialTheme.colorScheme.error
                "WARNING" -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
            },
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(alert.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            alert.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        StatusChip(alert.severity, tone = stateTone(alert.severity))
    }
}

@Composable
private fun MetricCard(metric: MetricDto, modifier: Modifier = Modifier) {
    LedgerCard(modifier = modifier) {
        Text(metric.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(listOfNotNull(metric.value, metric.unit).joinToString(" "), style = MaterialTheme.typography.displayMedium)
        metric.status?.let { StatusChip(it, tone = stateTone(it)) }
        metric.methodologyPeriod?.let { Text(stringResource(R.string.home_metric_period, it), style = MaterialTheme.typography.bodySmall) }
    }
}

/**
 * The headline chip never calls a project "sandbox" just because no project
 * summary exists yet. Sandbox is claimed only when the server reports a sandbox
 * adapter mode; an uncomputed project reads "no imagery". Kept pure so the
 * labelling rule can be unit tested without a Compose runtime.
 */
internal data class SatelliteHeadlineState(
    val chipText: String,
    val isSandbox: Boolean,
    val liveChange: NdviChangeDto?,
)

internal fun satelliteHeadlineState(change: NdviChangeDto?, legacyNdvi: NdviDto?): SatelliteHeadlineState {
    val liveChange = change?.takeIf { it.quality != "unavailable" }
    val knownMode = change?.adapterMode ?: legacyNdvi?.adapterMode
    val isSandbox = knownMode.equals("sandbox", ignoreCase = true)
    val chipText = when {
        liveChange != null -> liveChange.adapterMode ?: "live"
        isSandbox -> "sandbox"
        else -> "no imagery"
    }
    return SatelliteHeadlineState(chipText, isSandbox, liveChange)
}

/**
 * Replaces the placeholder NDVI line the dashboard used to carry. A real
 * change figure from `/satellite/change` drives the headline; the legacy
 * [NdviDto] on the dashboard is the fall-back for deployments that have
 * not run a refresh yet. The card never presents a sandbox number as
 * live — adapter mode is always visible and a partial coverage figure is
 * labelled partial.
 *
 * Layout only: [changeAbs] is the hero figure, the other three values are
 * its subtitle, and the partial-coverage sentence sits inside the same
 * sheet it qualifies instead of below it.
 */
@Composable
private fun SatelliteHeadline(
    change: NdviChangeDto?,
    legacyNdvi: NdviDto?,
    onOpenSatellite: () -> Unit,
) {
    val headline = satelliteHeadlineState(change, legacyNdvi)
    val isSandbox = headline.isSandbox
    val liveChange = headline.liveChange
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GroupHeading(stringResource(R.string.home_group_satellite_ndvi))
        GroupSheet {
            Row(
                modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatusChip(
                    // The headline mapper hands back the server's adapter-mode token so the pure
                    // labelling rule stays testable; only the two app-owned words are translated.
                    text = when (headline.chipText) {
                        "no imagery" -> stringResource(R.string.home_chip_no_imagery)
                        "sandbox" -> stringResource(R.string.satellite_adapter_sandbox)
                        else -> headline.chipText
                    },
                    tone = when {
                        liveChange != null -> stateTone(liveChange.adapterMode ?: "live")
                        isSandbox -> ChipTone.WARNING
                        else -> ChipTone.NEUTRAL
                    },
                )
                liveChange?.currentAcquiredAt?.let { acquired ->
                    Text(
                        stringResource(R.string.home_scene_acquired, formatInstant(acquired)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            when {
                liveChange != null -> {
                    val delta = liveChange.changeAbs
                    val figure = delta?.let { "${if (it >= 0) "+" else ""}${"%.3f".format(it)}" } ?: "—"
                    val figureColor = when {
                        delta == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        delta > 0.02 -> MaterialTheme.colorScheme.primary
                        delta < -0.02 -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    // Null rows stay omitted: the sheet never prints a zero for a
                    // measurement the server did not return.
                    val subtitle = listOfNotNull(
                        liveChange.meanNdvi?.let { stringResource(R.string.home_mean_ndvi, "%.3f".format(it)) },
                        liveChange.baselineMeanNdvi?.let { stringResource(R.string.home_baseline_mean, "%.3f".format(it)) },
                        stringResource(R.string.home_satellite_coverage, liveChange.coveragePct.toInt(), liveChange.plotCount),
                    ).joinToString(" · ")
                    Column(
                        modifier = Modifier.fillMaxWidth().sheetRow(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        GroupHeading(stringResource(R.string.satellite_change_delta))
                        // Tabular figures, so the hero line matches the ledger cells below it.
                        Text(
                            figure,
                            fontWeight = FontWeight.Bold,
                            color = figureColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.headlineMedium.merge(TabularFigures),
                        )
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (liveChange.coveragePct < 60.0 && liveChange.plotCount > 0) {
                        SheetNotice(
                            stringResource(R.string.home_partial_coverage_note),
                            MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    liveChange.resultHash?.let {
                        SheetDefRow(stringResource(R.string.home_result_hash), "${it.take(12)}…", monospace = true)
                    }
                }
                legacyNdvi != null -> {
                    HeroFigure(
                        caption = stringResource(R.string.satellite_change_delta),
                        figure = "—",
                        subtitle = stringResource(R.string.home_legacy_ndvi_hint),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().sheetRow(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusChip(stringResource(R.string.home_ndvi_status, legacyNdvi.status), tone = stateTone(legacyNdvi.status))
                        listOfNotNull(legacyNdvi.source, legacyNdvi.acquiredAt?.let { formatInstant(it, stringResource(R.string.satellite_timestamp_missing)) })
                            .joinToString(" · ")
                            .takeIf(String::isNotBlank)
                            ?.let { detail ->
                                Text(
                                    detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                    }
                }
                else -> HeroFigure(
                    caption = stringResource(R.string.satellite_change_delta),
                    figure = "—",
                    subtitle = stringResource(R.string.home_no_imagery_hint),
                )
            }
            Row(modifier = Modifier.fillMaxWidth().sheetRow()) {
                OutlinedButton(onClick = onOpenSatellite, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text(stringResource(R.string.home_action_open_satellite))
                }
            }
        }
    }
}

/** The absent case of the hero figure: same kicker, an em dash instead of a measurement. */
@Composable
private fun HeroFigure(caption: String, figure: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GroupHeading(caption)
        Text(
            figure,
            style = MaterialTheme.typography.headlineMedium.merge(TabularFigures),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A caveat that belongs to the figure above it: boxed inside the same sheet with a tone-led
 * start edge, so it reads as part of the measurement rather than as another alert.
 */
@Composable
private fun SheetNotice(text: String, accent: Color) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val shape = MaterialTheme.shapes.extraSmall
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(bottom = 14.dp)
            .clip(shape)
            .border(1.dp, line, shape)
            .drawBehind {
                val stroke = 2.dp.toPx()
                drawLine(accent, Offset(0f, 0f), Offset(0f, size.height), stroke)
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProjectMap(plots: List<PlotDto>) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GroupHeading(stringResource(R.string.home_group_project_plots), modifier = Modifier.weight(1f))
            Text(stringResource(R.string.home_plots_count, plots.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val unavailableText = stringResource(R.string.home_value_unavailable)
        if (plots.isEmpty()) {
            GroupSheet {
                Text(
                    stringResource(R.string.home_no_plots_body),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 22.dp),
                )
            }
            return@Column
        }
        var selected by remember { mutableStateOf<PlotDto?>(null) }
        val context = LocalContext.current
        // Marker snippets are assembled inside the remembered osmdroid block, which cannot call a
        // composable, so the snippet copy is resolved here and captured the way `plots` already is.
        val markerSnippets = ArrayList<String>(plots.size)
        for (plot in plots) {
            markerSnippets.add(
                plot.ndvi?.let { stringResource(R.string.home_marker_ndvi, "%.3f".format(it)) }
                    ?: stringResource(R.string.home_marker_ndvi_unavailable)
            )
        }
        key(plots) {
            val mapView = remember {
                MapView(context).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    setBuiltInZoomControls(false)
                    controller.setZoom(if (plots.size == 1) 15.0 else 13.0)
                    controller.setCenter(GeoPoint(plots.first().latitude, plots.first().longitude))
                    plots.forEachIndexed { index, plot ->
                        val marker = ndviPlotMarker(
                            this,
                            PlotMarker(plot.id, plot.label, plot.latitude, plot.longitude, plot.ndvi),
                            markerSnippets[index],
                        )
                        marker.setOnMarkerClickListener { _, _ ->
                            selected = plot
                            true
                        }
                        overlays.add(marker)
                        plot.boundary?.coordinates?.firstOrNull()?.let { ring ->
                            if (ring.size >= 3) {
                                val outline = Polygon().apply {
                                    points = ring.map { GeoPoint(it[1], it[0]) }
                                    fillColor = android.graphics.Color.argb(40, 0, 128, 0)
                                    strokeColor = android.graphics.Color.GREEN
                                    strokeWidth = 2f
                                }
                                overlays.add(outline)
                            }
                        }
                    }
                    if (plots.size > 1) {
                        val box = BoundingBox(
                            plots.maxOf { it.latitude }, plots.maxOf { it.longitude },
                            plots.minOf { it.latitude }, plots.minOf { it.longitude },
                        )
                        addOnFirstLayoutListener { _, _, _, _, _ -> zoomToBoundingBox(box, false, 48) }
                    }
                }
            }
            DisposableEffect(mapView) {
                mapView.onResume()
                onDispose {
                    mapView.onPause()
                    mapView.onDetach()
                }
            }
            // The osmdroid view fills the framed map; the licence credit is stamped over the
            // tiles it just drew rather than dropped in the text flow under them.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clipToBounds(),
            ) {
                AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
                MapAttribution(modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
        }
        Text(stringResource(R.string.home_map_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        selected?.let { plot ->
            GroupSheet {
                Row(
                    modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(plot.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        StatusChip(plot.status, tone = stateTone(plot.status))
                    }
                    Text(
                        stringResource(R.string.home_plot_ndvi_gps, plot.ndvi?.toString() ?: unavailableText, plot.latitude, plot.longitude),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1.25f),
                    )
                }
                plot.areaHectares?.let { SheetDefRow(stringResource(R.string.home_plot_area_label), stringResource(R.string.home_plot_area_ha, groupThousands(it))) }
                SheetDefRow(stringResource(R.string.home_plot_id_label), plot.id, monospace = true)
            }
        }
    }
}
