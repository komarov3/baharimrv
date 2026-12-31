package ke.co.baharilink.baharimrv.ui.planting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ProjectActivityDto
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlantingListScreen(
    viewModel: PlantingListViewModel = hiltViewModel(),
    onBack: () -> Unit,
    projectId: String,
    onActivityClick: (String) -> Unit,
    onCreate: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(projectId) { viewModel.load(projectId) }

    Scaffold(
        topBar = {
            BahariAppBar(title = stringResource(R.string.plant_list_title), onBack = onBack)
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreate) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.plant_activity_new))
            }
        },
    ) { padding ->
        when (val activities = state.activities) {
            is LoadState.Loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                repeat(3) { SkeletonCard() }
            }
            is LoadState.Error -> Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                ErrorState(text = activities.text, onRetry = { viewModel.load(projectId) })
            }
            is LoadState.Success -> {
                val items = activities.data
                val pageSize = PlantingListViewModel.PAGE_SIZE
                val filtered = remember(items, state.query) { items.filter { matchesQuery(it, state.query) } }
                val pageCount = maxOf(1, ceil(filtered.size / pageSize.toDouble()).toInt())
                val page = state.page.coerceIn(0, pageCount - 1)
                // Paging stays in the ViewModel; the control reads as cumulative loading.
                val visible = remember(filtered, page) { filtered.take((page + 1) * pageSize) }
                val remaining = filtered.size - visible.size

                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        SearchField(
                            query = state.query,
                            onQueryChange = viewModel::setQuery,
                        )
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = matchCountLabel(items.size, filtered.size, state.query.isBlank()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { shareActivitiesCsv(context, filtered) },
                                enabled = filtered.isNotEmpty(),
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.plant_export_csv))
                            }
                        }
                    }

                    if (filtered.isEmpty()) {
                        item {
                            if (items.isEmpty()) {
                                EmptyState(
                                    title = stringResource(R.string.plant_empty_title),
                                    detail = stringResource(R.string.plant_empty_detail),
                                    actionLabel = stringResource(R.string.plant_activity_new),
                                    onAction = onCreate,
                                )
                            } else {
                                EmptyState(
                                    title = stringResource(R.string.plant_no_matches, state.query.trim()),
                                    detail = stringResource(R.string.plant_search_covers),
                                    actionLabel = stringResource(R.string.plant_clear_search),
                                    onAction = { viewModel.setQuery("") },
                                )
                            }
                        }
                    } else {
                        item {
                            GroupSheet {
                                visible.forEachIndexed { index, activity ->
                                    ActivityRow(
                                        activity = activity,
                                        divider = index > 0,
                                        onClick = { onActivityClick(activity.id) },
                                    )
                                }
                                if (remaining > 0) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .sheetRow(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.plant_showing_of, visible.size, filtered.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = { viewModel.setPage(page + 1) }) {
                                            Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.plant_load_more, minOf(remaining, pageSize)))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tonal search bar: quiet at rest, no floating label, clear affordance only once there is text. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.plant_search_placeholder)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.plant_clear_search))
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = if (dark) colors.surfaceContainerHigh else colors.surfaceVariant,
            disabledContainerColor = colors.surfaceVariant,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
            cursorColor = colors.primary,
        ),
    )
}

@Composable
private fun matchCountLabel(total: Int, matched: Int, unfiltered: Boolean): AnnotatedString =
    buildAnnotatedString {
        val bold = SpanStyle(
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
        if (unfiltered) {
            withStyle(bold) { append(total.toString()) }
            append(" ")
            append(stringResource(if (total == 1) R.string.plant_count_activity else R.string.plant_count_activities))
        } else {
            withStyle(bold) { append(matched.toString()) }
            append(" ")
            append(stringResource(R.string.plant_count_of_match, total))
        }
    }

@Composable
private fun ActivityRow(activity: ProjectActivityDto, divider: Boolean, onClick: () -> Unit) {
    val status = activity.status
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sheetRow(divider)
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = activity.plotId.ifBlank { stringResource(R.string.queue_row_activity, activity.id.take(8)) },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusDot(
                text = status.replaceFirstChar { c -> c.uppercaseChar() },
                tone = activityStatusTone(status),
            )
        }
        Text(
            text = activity.title?.takeIf { it.isNotBlank() }
                ?: activity.activityType.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyMedium,
        )
        val meta = activityRowMeta(activity)
        if (meta != null) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Period and methodology on one quiet line; either may be absent. */
@Composable
private fun activityRowMeta(activity: ProjectActivityDto): String? {
    val period = formatPeriod(activity.periodStart, activity.periodEnd)
    val methodology = activity.methodologyVersion?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.plant_methodology_version, it.removePrefix("v"))
    }
    return listOfNotNull(period, methodology).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** The single status encoding for planting rows and the report header. */
internal fun activityStatusTone(status: String): ChipTone = when {
    status.equals("complete", ignoreCase = true) -> ChipTone.POSITIVE
    status.equals("open", ignoreCase = true) -> ChipTone.WARNING
    status.equals("due", ignoreCase = true) -> ChipTone.ERROR
    else -> ChipTone.NEUTRAL
}

private val periodOut = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
private val periodOutShort = DateTimeFormatter.ofPattern("d MMM", Locale.US)

/** ISO dates read as "5 Jan – 31 Mar 2026"; unparseable values fall back to the raw string. */
internal fun formatPeriod(start: String?, end: String?): String? {
    val s = start?.takeIf { it.isNotBlank() }
    val e = end?.takeIf { it.isNotBlank() }
    if (s == null && e == null) return null
    val sd = s?.let { runCatching { LocalDate.parse(it.take(10), DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull() }
    val ed = e?.let { runCatching { LocalDate.parse(it.take(10), DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull() }
    if (sd != null && ed != null) {
        return if (sd.year == ed.year) {
            "${sd.format(periodOutShort)} – ${ed.format(periodOut)}"
        } else {
            "${sd.format(periodOut)} – ${ed.format(periodOut)}"
        }
    }
    if (sd != null) return sd.format(periodOut)
    if (ed != null) return ed.format(periodOut)
    return listOfNotNull(s, e).joinToString(" – ")
}
