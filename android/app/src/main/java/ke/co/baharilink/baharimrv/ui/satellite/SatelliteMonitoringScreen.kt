package ke.co.baharilink.baharimrv.ui.satellite

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Satellite
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.NdviChangeDto
import ke.co.baharilink.baharimrv.data.remote.SatelliteLegendStopDto
import ke.co.baharilink.baharimrv.data.remote.SatelliteOverlayDto
import ke.co.baharilink.baharimrv.data.remote.SatellitePassDto
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.BahariButton
import ke.co.baharilink.baharimrv.ui.components.BahariButtonVariant
import ke.co.baharilink.baharimrv.ui.components.BahariCard
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.FigureCell
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.MapAttribution
import ke.co.baharilink.baharimrv.ui.components.MapOverlayLabel
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.stateTone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SatelliteMonitoringScreen(
    viewModel: SatelliteMonitoringViewModel = hiltViewModel(),
    onBack: () -> Unit,
    projectId: String,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val markers = viewModel.plotMarkers()

    LaunchedEffect(projectId) {
        viewModel.setProjectId(projectId)
        if (projectId.isNotBlank()) viewModel.load(projectId, "")
    }

    Scaffold(
        topBar = {
            BahariAppBar(title = stringResource(R.string.satellite_title), onBack = onBack)
        },
    ) { padding ->
        val overlay = state.overlayData
        val change = (state.change as? LoadState.Success)?.data
        val overlayError = (state.overlay as? LoadState.Error)?.text
        val tileProvider = remember(state.activeScene) { viewModel.tileProvider() }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (overlay != null && !state.isSandbox) {
                item(key = "imagery") {
                    ImageryCard(
                        overlay = overlay,
                        markers = markers,
                        tileProvider = tileProvider,
                    )
                }
                // Lifted out of the 280 dp map box: the map keeps its height, the screen grows
                // by the list, and the corner it used to cover shows bare tiles instead.
                item(key = "legend") {
                    LegendList(legend = overlay.legend, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            item(key = "overlay-status") {
                when {
                    state.overlay is LoadState.Loading -> LoadingState(stringResource(R.string.satellite_loading_overlay))
                    overlayError != null -> ErrorState(text = overlayError, onRetry = viewModel::retry)
                    state.summaryMissing -> MissingSummaryNotice(modifier = Modifier.padding(horizontal = 16.dp))
                    state.isSandbox -> SandboxNotice(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            if (state.latestPass !is LoadState.Error || overlayError == null) {
                item(key = "latest") {
                    when (val lp = state.latestPass) {
                        is LoadState.Loading -> LoadingState(stringResource(R.string.satellite_loading_passes))
                        is LoadState.Error -> ErrorState(text = lp.text, onRetry = viewModel::retry)
                        is LoadState.Success -> {
                            val pass = lp.data
                            if (pass != null && state.canShowLegacyPass(pass)) {
                                LastPassCard(
                                    pass = pass,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (change != null) {
                item(key = "change") {
                    ChangeCard(
                        change = change,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else if (state.change is LoadState.Error && overlayError == null) {
                item(key = "change-error") {
                    ErrorState(text = (state.change as LoadState.Error).text, onRetry = viewModel::retry)
                }
            } else if (state.loading) {
                item(key = "change-loading") {
                    LoadingState(stringResource(R.string.satellite_loading_change))
                }
            }

            if (state.passes !is LoadState.Error || overlayError == null) {
                item(key = "acquisitions-title") {
                    Text(
                        stringResource(R.string.satellite_acquisitions_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                when (val passState = state.passes) {
                    is LoadState.Loading -> item(key = "acquisitions-loading") {
                        LoadingState(stringResource(R.string.satellite_loading_passes))
                    }
                    is LoadState.Error -> item(key = "acquisitions-error") {
                        ErrorState(text = passState.text, onRetry = viewModel::retry)
                    }
                    is LoadState.Success -> {
                        val passList = viewModel.acquisitions().filter { state.canShowLegacyPass(it) }
                        if (passList.isEmpty()) {
                            item(key = "acquisitions-empty") {
                                EmptyState(
                                    title = stringResource(R.string.satellite_acquisitions_empty_title),
                                    detail = stringResource(R.string.satellite_acquisitions_empty_detail),
                                )
                            }
                        } else {
                            items(passList, key = { it.id }) { pass ->
                                AcquisitionRow(
                                    pass = pass,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "refresh") {
                RefreshAction(
                    refreshing = state.refreshing,
                    inFlight = state.refreshInFlight,
                    refreshError = state.refreshError,
                    onClick = viewModel::refresh,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ImageryCard(
    overlay: SatelliteOverlayDto,
    markers: List<PlotMarker>,
    tileProvider: NdviTileProvider?,
) {
    val context = LocalContext.current
    BahariCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        val centre = remember(markers, overlay) {
            markers.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
                ?: overlay.bbox?.let {
                    GeoPoint((it.minLat + it.maxLat) / 2.0, (it.minLon + it.maxLon) / 2.0)
                }
                ?: GeoPoint(-4.05, 39.67)
        }
        val bbox = overlay.bbox
        // Prefer the scene footprint: it keeps the camera inside the NDVI tile zoom
        // range. Fall back to the plot points when there is no footprint yet.
        val fitBox = remember(markers, bbox) {
            when {
                bbox != null -> BoundingBox(bbox.maxLat, bbox.maxLon, bbox.minLat, bbox.minLon)
                markers.isEmpty() -> null
                else -> BoundingBox(
                    markers.maxOf { it.latitude }, markers.maxOf { it.longitude },
                    markers.minOf { it.latitude }, markers.minOf { it.longitude },
                )
            }
        }
        val noNdviLabel = stringResource(R.string.satellite_marker_no_ndvi)
        // Read inside the map builder, which is not a composition, so the band names resolve here.
        val bandUnavailable = stringResource(R.string.home_marker_ndvi_unavailable)
        val bandDense = stringResource(R.string.satellite_band_dense)
        val bandModerate = stringResource(R.string.satellite_band_moderate)
        val bandLow = stringResource(R.string.satellite_band_low)
        val bandVeryLow = stringResource(R.string.satellite_band_very_low)
        val bandBare = stringResource(R.string.satellite_band_bare)
        fun bandLabel(ndvi: Double?): String = when (ndvi) {
            null -> bandUnavailable
            in 0.6..1.0 -> bandDense
            in 0.45..0.6 -> bandModerate
            in 0.3..0.45 -> bandLow
            in 0.1..0.3 -> bandVeryLow
            else -> bandBare
        }
        Box(modifier = Modifier.fillMaxWidth().height(280.dp)) {
            // Rebuild the map only when the scene (tileProvider) or the plots
            // change, so panning and zooming are never reset by a recomposition.
            key(tileProvider, markers) {
                val mapView = remember {
                    MapView(context).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        setBuiltInZoomControls(false)
                        setHorizontalMapRepetitionEnabled(false)
                        setVerticalMapRepetitionEnabled(false)
                        setMinZoomLevel(NdviTileProvider.MIN_ZOOM.toDouble())
                        setMaxZoomLevel(NdviTileProvider.MAX_ZOOM.toDouble())
                        controller.setZoom(if (markers.isEmpty()) 12.0 else 14.0)
                        controller.setCenter(centre)
                        if (tileProvider != null) {
                            overlays.add(ndviTilesOverlay(context, tileProvider))
                        }
                        markers.forEach { plot ->
                            val snippet = plot.ndvi?.let { bandLabel(it) } ?: noNdviLabel
                            overlays.add(ndviPlotMarker(this, plot, snippet))
                        }
                        if (fitBox != null) {
                            addOnFirstLayoutListener { _, _, _, _, _ ->
                                zoomToBoundingBox(fitBox, false, 48)
                            }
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
                AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.small))
            }
            StatusChip(
                text = overlay.adapterMode,
                tone = stateTone(overlay.adapterMode),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
            overlay.acquiredAt?.let { acquired ->
                MapOverlayLabel(
                    text = stringResource(R.string.satellite_acquired_label, formatAcquiredDate(acquired)),
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                )
            }
            // The OpenStreetMap credit stays pinned over the tiles: it is a licence
            // obligation, not chrome, so it cannot ride along with the legend list.
            MapAttribution(modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
    }
}

/**
 * The legend as a readable table under the map: each server stop with its own colour and its
 * own NDVI range. Rendered only when the overlay actually ships stops, and token-driven so it
 * follows the scheme instead of sitting on glass over the tiles.
 */
@Composable
private fun LegendList(legend: List<SatelliteLegendStopDto>, modifier: Modifier = Modifier) {
    if (legend.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GroupHeading(stringResource(R.string.satellite_legend_generic))
        GroupSheet {
            legend.forEachIndexed { index, stop ->
                Row(
                    modifier = Modifier.fillMaxWidth().sheetRow(divider = index > 0),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .background(Color(android.graphics.Color.parseColor(stop.color)), RoundedCornerShape(2.dp)),
                    )
                    Text(
                        stringResource(legendLabelRes(stop.labelKey)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        String.format(Locale.US, "%.2f – %.2f", stop.min, stop.max),
                        style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MissingSummaryNotice(modifier: Modifier = Modifier) {
    BahariCard(modifier = modifier) {
        Text(stringResource(R.string.satellite_missing_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.satellite_missing_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SandboxNotice(modifier: Modifier = Modifier) {
    BahariCard(modifier = modifier) {
        Text(stringResource(R.string.satellite_sandbox_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.satellite_sandbox_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        StatusChip(
            text = stringResource(R.string.satellite_adapter_sandbox),
            tone = ChipTone.WARNING,
        )
    }
}

@Composable
private fun LastPassCard(pass: SatellitePassDto, modifier: Modifier = Modifier) {
    BahariCard(modifier = modifier) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Satellite, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.satellite_last_pass_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            StatusChip(text = pass.adapterMode.orEmpty(), tone = stateTone(pass.adapterMode.orEmpty()))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            pass.sceneId ?: pass.id,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(
                R.string.satellite_last_pass_meta,
                relativeAge(pass.acquiredAt),
                groupThousands(pass.cloudCoverPct?.toInt()?.toString() ?: "–"),
            ),
            style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        pass.acquiredAt?.let {
            Text(
                formatAcquiredDate(it),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!pass.quality.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            StatusChip(text = pass.quality, tone = stateTone(pass.quality))
        }
    }
}

/**
 * The comparative figure leads. Mean NDVI, baseline mean and coverage become its source line
 * instead of three sibling rows, and the partial-coverage caveat sits in the same sheet directly
 * under the number it qualifies.
 */
@Composable
private fun ChangeCard(change: NdviChangeDto, modifier: Modifier = Modifier) {
    val deltaLabel = stringResource(R.string.satellite_change_delta)
    val meanLabel = stringResource(R.string.satellite_change_mean_ndvi)
    val baselineLabel = stringResource(R.string.satellite_change_baseline)
    val coverageLabel = stringResource(R.string.satellite_change_coverage)
    val coverageValue = stringResource(R.string.satellite_change_coverage_value, change.coveragePct.toInt(), change.plotCount)
    val partialTitle = stringResource(R.string.satellite_partial_title)
    val partialBody = stringResource(R.string.satellite_partial_body)
    val changeAbs = change.changeAbs
    val sign = if (changeAbs != null && changeAbs >= 0) "+" else ""
    val source = listOfNotNull(
        change.meanNdvi?.let { "$meanLabel ${formatNdvi(it)}" },
        change.baselineMeanNdvi?.let { "$baselineLabel ${formatNdvi(it)}" },
        "$coverageLabel $coverageValue",
    ).joinToString(" · ")

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GroupHeading(stringResource(R.string.satellite_change_title), modifier = Modifier.weight(1f))
            StatusChip(text = change.quality, tone = stateTone(change.quality))
        }
        GroupSheet {
            FigureCell(
                label = deltaLabel,
                value = changeAbs?.let { "$sign${formatNdvi(it)}" } ?: stringResource(R.string.ndvi_value_not_available),
                source = source,
                absent = changeAbs == null,
                modifier = Modifier.sheetRow(divider = false),
            )
            if (change.coveragePct < 60.0 && change.plotCount > 0) {
                Column(modifier = Modifier.sheetRow(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        partialTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        partialBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AcquisitionRow(pass: SatellitePassDto, modifier: Modifier = Modifier) {
    BahariCard(modifier = modifier) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(pass.sceneId ?: pass.id, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            pass.cloudCoverPct?.let {
                Text(
                    stringResource(R.string.satellite_cloud_label, it.toInt()),
                    style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            StatusChip(text = pass.adapterMode.orEmpty(), tone = stateTone(pass.adapterMode.orEmpty()))
        }
        if (pass.passType == "baseline") {
            Text(
                stringResource(R.string.satellite_acquisition_baseline),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        pass.acquiredAt?.let {
            Text(
                formatAcquiredDate(it),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RefreshAction(
    refreshing: Boolean,
    inFlight: Boolean,
    refreshError: UiText?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BahariButton(
            onClick = onClick,
            variant = BahariButtonVariant.OUTLINED,
            modifier = Modifier.fillMaxWidth(),
            enabled = !refreshing,
        ) {
            if (inFlight) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.size(8.dp))
            Text(
                if (inFlight) stringResource(R.string.satellite_refresh_running)
                else stringResource(R.string.satellite_refresh_action),
            )
        }
        refreshError?.let {
            Text(
                it.resolve(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Tabular figures so dates, cloud cover and NDVI ranges align down a column. */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

private fun formatNdvi(value: Double): String = "%.3f".format(value)

private fun formatAcquiredDate(value: String): String {
    val parsed = runCatching {
        OffsetDateTime.parse(value).toInstant().atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy • HH:mm"))
    }.getOrNull()
    return parsed ?: value
}

@Composable
private fun relativeAge(value: String?): String {
    if (value.isNullOrBlank()) return stringResource(R.string.satellite_timestamp_missing)
    val instant = runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull() ?: return value
    val now = Instant.now()
    val minutes = ChronoUnit.MINUTES.between(instant, now)
    return when {
        minutes < 1 -> stringResource(R.string.satellite_relative_just_now)
        minutes < 60 -> stringResource(R.string.satellite_relative_minutes, minutes)
        minutes < 60 * 24 -> stringResource(R.string.satellite_relative_hours, minutes / 60)
        else -> stringResource(R.string.satellite_relative_days, minutes / (60 * 24))
    }
}

private fun legendLabelRes(labelKey: String): Int = when (labelKey) {
    "satellite.legend.bare" -> R.string.satellite_legend_bare
    "satellite.legend.verylow" -> R.string.satellite_legend_very_low
    "satellite.legend.low" -> R.string.satellite_legend_low
    "satellite.legend.moderate" -> R.string.satellite_legend_moderate
    "satellite.legend.dense" -> R.string.satellite_legend_dense
    else -> R.string.satellite_legend_generic
}
