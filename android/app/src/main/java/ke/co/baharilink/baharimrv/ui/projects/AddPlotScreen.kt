package ke.co.baharilink.baharimrv.ui.projects

import android.Manifest
import ke.co.baharilink.baharimrv.ui.resolve
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.domain.boundaryPolygon
import ke.co.baharilink.baharimrv.domain.closeRing
import ke.co.baharilink.baharimrv.domain.formatCoordinateAccuracy
import ke.co.baharilink.baharimrv.domain.isValidBoundary
import ke.co.baharilink.baharimrv.domain.ringAreaHectares
import ke.co.baharilink.baharimrv.domain.ringCentroid
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.BahariButton
import ke.co.baharilink.baharimrv.ui.components.BahariButtonVariant
import ke.co.baharilink.baharimrv.ui.components.BahariChip
import ke.co.baharilink.baharimrv.ui.components.BoundaryCaptureMap
import ke.co.baharilink.baharimrv.ui.components.ChipColor
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.MapOverlayLabel
import ke.co.baharilink.baharimrv.ui.components.StickyFooter
import ke.co.baharilink.baharimrv.ui.components.recentGpsFix

private enum class CaptureMode { TAP, WALK }

@Composable
fun AddPlotScreen(
    projectId: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: AddPlotViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var siteName by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("P1") }
    var area by remember { mutableStateOf("1.0") }
    var latitude by remember { mutableStateOf("") }
    var longitude by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(CaptureMode.TAP) }
    val vertices = remember { mutableStateListOf<Pair<Double, Double>>() }
    var gpsAccuracy by remember { mutableStateOf<Double?>(null) }
    var message by remember { mutableStateOf<UiText?>(null) }

    val ring = remember(vertices.toList()) { closeRing(vertices.toList()) }
    val surveyed = vertices.size >= 3 && isValidBoundary(ring)
    val derivedArea = if (surveyed) ringAreaHectares(ring) else null

    // Same sentences, same rule, each one printed under the field it indicts instead of in a
    // pile below the form. Anything else (permission / no-fix copy) stays general.
    val nameCodeMessage = message.takeIf { it == UiText(R.string.proj_err_name_code_required) }
    val coordsMessage = message.takeIf { it == UiText(R.string.proj_err_capture_or_coords) }
    val areaMessage = message.takeIf { it == UiText(R.string.proj_err_area_hectares) }
    val generalMessage = message?.takeIf {
        it != nameCodeMessage && it != coordsMessage && it != areaMessage
    }
    val stampPoint = if (surveyed && derivedArea != null) ringCentroid(ring)
    else latitude.toDoubleOrNull()?.let { la -> longitude.toDoubleOrNull()?.let { lo -> la to lo } }
    val mapStamp = listOfNotNull(
        stampPoint?.let { "${it.first}, ${it.second}" },
        gpsAccuracy?.let { "±${formatCoordinateAccuracy(it)} m" },
    ).joinToString(" · ")

    LaunchedEffect(state.savedPlotId) {
        if (state.savedPlotId != null) onSaved()
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            val fix = recentGpsFix(context)
            if (fix != null) {
                latitude = fix.latitude.toString()
                longitude = fix.longitude.toString()
                gpsAccuracy = fix.accuracyM
            } else {
                message = UiText(R.string.proj_msg_location_unavailable)
            }
        } else {
            message = UiText(R.string.proj_msg_location_denied)
        }
    }

    fun requestLocation() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else {
            val fix = recentGpsFix(context)
            if (fix != null) {
                latitude = fix.latitude.toString()
                longitude = fix.longitude.toString()
                gpsAccuracy = fix.accuracyM
            } else {
                message = UiText(R.string.proj_msg_location_unavailable)
            }
        }
    }

    fun recordVertex() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        val fix = recentGpsFix(context)
        if (fix != null) {
            vertices.add(fix.longitude to fix.latitude)
            gpsAccuracy = fix.accuracyM
        } else {
            message = UiText(R.string.proj_msg_location_unavailable_walk)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // The screen opened on a bare title with no back control; the project it writes into
        // is now visible in the bar, and the arrow uses the app's own "Back" label.
        BahariAppBar(title = stringResource(R.string.proj_add_plot_title), subtitle = projectId, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = siteName,
                    onValueChange = { siteName = it },
                    label = { Text(stringResource(R.string.proj_field_site_name)) },
                    singleLine = true,
                    isError = nameCodeMessage != null,
                    supportingText = { nameCodeMessage?.let { Text(it.resolve()) } },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(stringResource(R.string.proj_field_plot_code)) },
                    singleLine = true,
                    isError = nameCodeMessage != null,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GroupHeading(stringResource(R.string.proj_group_plot_boundary))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BahariChip(stringResource(R.string.proj_chip_tap_corners), selected = mode == CaptureMode.TAP, color = ChipColor.GREEN, onClick = { mode = CaptureMode.TAP })
                    BahariChip(stringResource(R.string.proj_chip_walk_perimeter), selected = mode == CaptureMode.WALK, color = ChipColor.GREEN, onClick = { mode = CaptureMode.WALK })
                }
                Box(modifier = Modifier.fillMaxWidth().height(260.dp)) {
                    BoundaryCaptureMap(
                        vertices = vertices,
                        tapEnabled = { mode == CaptureMode.TAP },
                        onVertex = { lon, lat -> vertices.add(lon to lat) },
                        modifier = Modifier.matchParentSize(),
                    )
                    // The fix this screen already holds and uploads, stamped where it is read:
                    // a bare figure, because the provider that answered is not recorded.
                    if (mapStamp.isNotBlank()) {
                        MapOverlayLabel(mapStamp, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BahariButton(onClick = { if (vertices.isNotEmpty()) vertices.removeAt(vertices.size - 1) }, variant = BahariButtonVariant.OUTLINED, small = true, enabled = vertices.isNotEmpty()) { Text(stringResource(R.string.proj_action_undo)) }
                    BahariButton(onClick = { vertices.clear() }, variant = BahariButtonVariant.GHOST, small = true, enabled = vertices.isNotEmpty()) { Text(stringResource(R.string.proj_action_clear)) }
                    if (mode == CaptureMode.WALK) {
                        BahariButton(onClick = { recordVertex() }, variant = BahariButtonVariant.GREEN, small = true) { Text(stringResource(R.string.proj_action_record_gps_vertex)) }
                    }
                }
                Text(
                    if (mode == CaptureMode.TAP) stringResource(R.string.proj_hint_tap_corners)
                    else stringResource(R.string.proj_hint_walk_perimeter),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (surveyed && derivedArea != null) {
                    Text(
                        stringResource(
                            R.string.proj_plot_surveyed_derived_ha,
                            String.format(Locale.US, "%.2f", derivedArea),
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Text(
                        stringResource(R.string.proj_plot_approximate_fallback),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GroupHeading(stringResource(R.string.proj_group_approximate_fallback))
                Text(
                    stringResource(R.string.proj_addplot_fallback_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = area,
                    onValueChange = { area = it },
                    label = { Text(stringResource(R.string.proj_field_area_ha)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = areaMessage != null,
                    supportingText = { areaMessage?.let { Text(it.resolve()) } },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = latitude,
                        onValueChange = { latitude = it },
                        label = { Text(stringResource(R.string.mon_field_latitude)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        isError = coordsMessage != null,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = longitude,
                        onValueChange = { longitude = it },
                        label = { Text(stringResource(R.string.proj_field_longitude)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        isError = coordsMessage != null,
                        supportingText = { coordsMessage?.let { Text(it.resolve()) } },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.weight(1f),
                    )
                }
                BahariButton(onClick = { requestLocation() }, variant = BahariButtonVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.proj_action_use_current_location)) }
                generalMessage?.let {
                    Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }

            state.error?.let {
                Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }

        StickyFooter {
            BahariButton(
                onClick = {
                    message = null
                    if (siteName.isBlank() || code.isBlank()) {
                        message = UiText(R.string.proj_err_name_code_required)
                        return@BahariButton
                    }
                    if (surveyed && derivedArea != null) {
                        val (lat, lon) = ringCentroid(ring)
                        viewModel.save(
                            projectId, siteName, code, lat, lon,
                            String.format(Locale.US, "%.6f", derivedArea),
                            boundaryPolygon(ring), gpsAccuracy,
                        )
                    } else {
                        val lat = latitude.toDoubleOrNull()
                        val lon = longitude.toDoubleOrNull()
                        if (lat == null || lon == null) {
                            message = UiText(R.string.proj_err_capture_or_coords)
                            return@BahariButton
                        }
                        if (area.toDoubleOrNull() == null) {
                            message = UiText(R.string.proj_err_area_hectares)
                            return@BahariButton
                        }
                        viewModel.save(projectId, siteName, code, lat, lon, area, null, gpsAccuracy)
                    }
                },
                variant = BahariButtonVariant.GREEN,
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (state.saving) stringResource(R.string.plant_saving) else stringResource(R.string.proj_action_save_plot)) }
            BahariButton(onClick = onBack, variant = BahariButtonVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_back)) }
        }
    }
}
