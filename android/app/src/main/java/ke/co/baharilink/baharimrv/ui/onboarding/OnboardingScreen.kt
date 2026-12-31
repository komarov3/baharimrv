package ke.co.baharilink.baharimrv.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.ui.components.BahariMrvLogo
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.dashedBorder
import ke.co.baharilink.baharimrv.ui.theme.extendedColors
import kotlinx.coroutines.launch

/**
 * The first-run feature tour, shown between a fresh sign-in and the app shell.
 *
 * Every preview card mirrors a screen that exists in the shell — dashboard, offline capture form,
 * satellite summary, verification queue, activity ledger — drawn with the demo seed's values and
 * labelled as an example. Nothing inside the previews pretends to be interactive: the action chips
 * are surfaces, not buttons, so a user cannot tap their way to a state the backend never confirmed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnboardingScreen(
    session: SessionMetadata?,
    status: OnboardingStatus,
    viewModel: OnboardingViewModel,
    onFinish: (TourRole) -> Unit,
    onSkip: (TourRole) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState { tourSteps.size }
    var roleCode by rememberSaveable { mutableStateOf(initialTourRole(status, session).code) }
    val role = TourRole.fromCode(roleCode)
    val highlight = tourHighlight(role)

    // System back walks the tour backwards instead of dropping the user into a shell they have not
    // seen explained; on the first page it is left alone so the normal Android back still applies.
    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TourHeader(session = session, onSkip = { onSkip(role) })
            TourProgress(
                currentPage = pagerState.currentPage,
                steps = tourSteps,
                onStepClick = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                pageSpacing = 12.dp,
            ) { page ->
                TourPage(
                    step = tourSteps[page],
                    selectedRole = role,
                    highlight = highlight,
                    onRoleSelected = { picked ->
                        roleCode = picked.code
                        viewModel.selectRole(picked)
                    },
                    onJumpToStop = {
                        scope.launch { pagerState.animateScrollToPage(tourHighlightIndex(role)) }
                    },
                )
            }

            TourFooter(
                page = pagerState.currentPage,
                lastPage = tourSteps.lastIndex,
                role = role,
                onBack = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                onContinue = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                onFinish = { onFinish(role) },
            )
        }
    }
}

@Composable
private fun TourHeader(session: SessionMetadata?, onSkip: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BahariMrvLogo(size = 34.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (session != null && session.displayName.isNotBlank()) {
                    stringResource(R.string.onboarding_signed_in_as, session.displayName)
                } else {
                    stringResource(R.string.onboarding_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onSkip) { Text(stringResource(R.string.onboarding_skip)) }
    }
}

/**
 * Six segments standing in for the rail in the design study: position reads as progress.
 *
 * The counter sits on the same line as the segments it describes — it is a readout of the rail, not a
 * caption under it. Segment geometry, the reached fill and the disabled current segment are unchanged.
 */
@Composable
private fun TourProgress(currentPage: Int, steps: List<TourStep>, onStepClick: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            steps.forEachIndexed { index, _ ->
                val reached = index <= currentPage
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = index != currentPage) { onStepClick(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (index == currentPage) 7.dp else 4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (reached) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.onboarding_step_counter, currentPage + 1, steps.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun TourPage(
    step: TourStep,
    selectedRole: TourRole,
    highlight: TourSection,
    onRoleSelected: (TourRole) -> Unit,
    onJumpToStop: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MicroLabel(stringResource(step.eyebrowRes))
        Text(stringResource(step.titleRes), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(step.bodyRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when (step.section) {
            TourSection.Role -> {
                // The caveat belongs before the tap, not after it: this choice grants nothing.
                HintNote(stringResource(step.hintRes))
                RolePicker(selected = selectedRole, onSelect = onRoleSelected)
                TextButton(onClick = onJumpToStop) { Text(stringResource(R.string.onboarding_jump_to_stop)) }
            }
            TourSection.Project -> ProjectPreviewCard(emphasised = highlight == TourSection.Project)
            TourSection.FieldCapture -> CapturePreviewCard(emphasised = highlight == TourSection.FieldCapture)
            TourSection.Satellite -> SatellitePreviewCard(emphasised = highlight == TourSection.Satellite)
            TourSection.Verification -> VerificationPreviewCard(emphasised = highlight == TourSection.Verification)
            TourSection.ProofLedger -> LedgerPreviewCard(emphasised = highlight == TourSection.ProofLedger)
        }

        if (step.section != TourSection.Role) {
            // Provenance belongs to the card, so it stays bare text with a hairline above it rather than a box.
            HorizontalRule()
            Text(
                stringResource(R.string.onboarding_example_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HintNote(stringResource(step.hintRes))
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * A focus picker, not a permission grant. The role on the account decides what the signed-in user
 * can actually do; this only chooses which stop the tour marks as theirs and which screen they
 * land on, so it is safe to offer all four regardless of what the server granted.
 */
@Composable
private fun RolePicker(selected: TourRole, onSelect: (TourRole) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tourRoles.chunked(2).forEach { rowRoles ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowRoles.forEach { candidate ->
                    val isSelected = candidate == selected
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .selectable(selected = isSelected, onClick = { onSelect(candidate) }, role = Role.RadioButton)
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                                        MaterialTheme.shapes.medium,
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                        shape = MaterialTheme.shapes.medium,
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(candidate.labelRes),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Text(
                                stringResource(candidate.blurbRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                // Pad an odd final row so both columns keep the same width instead of one full card.
                if (rowRoles.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ProjectPreviewCard(emphasised: Boolean) {
    TourCard(emphasised = emphasised) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.onboarding_project_name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StatusChip(stringResource(R.string.onboarding_chip_active), tone = ChipTone.POSITIVE)
        }
        Text(
            stringResource(R.string.onboarding_project_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Counts match the demo seed: one site, two plots, two monitors for Mikoko Park.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniStat(stringResource(R.string.onboarding_stat_site), "1", Modifier.weight(1f))
            MiniStat(stringResource(R.string.onboarding_stat_plots), "2", Modifier.weight(1f))
            MiniStat(stringResource(R.string.onboarding_stat_monitors), "2", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PreviewChip(stringResource(R.string.onboarding_action_planting))
            PreviewChip(stringResource(R.string.onboarding_action_satellite))
            PreviewChip(stringResource(R.string.onboarding_action_verification))
        }
        MicroLabel(stringResource(R.string.onboarding_plots_title))
        PlotRow(stringResource(R.string.onboarding_plot_one), stringResource(R.string.onboarding_plot_one_detail))
        PlotRow(stringResource(R.string.onboarding_plot_two), stringResource(R.string.onboarding_plot_two_detail))
    }
}

@Composable
private fun PlotRow(code: String, detail: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            code,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun CapturePreviewCard(emphasised: Boolean) {
    TourCard(emphasised = emphasised) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.onboarding_capture_card_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StatusChip(stringResource(R.string.onboarding_chip_queued), tone = ChipTone.WARNING)
        }
        KeyValue(stringResource(R.string.onboarding_field_plot), stringResource(R.string.onboarding_field_plot_value))
        KeyValue(stringResource(R.string.onboarding_field_gps), stringResource(R.string.onboarding_field_gps_value), monospace = true)
        KeyValue(stringResource(R.string.onboarding_field_species), stringResource(R.string.onboarding_field_species_value))
        KeyValue(stringResource(R.string.onboarding_field_planted), stringResource(R.string.onboarding_field_planted_value))
        KeyValue(stringResource(R.string.onboarding_field_alive), stringResource(R.string.onboarding_field_alive_value))
        KeyValue(stringResource(R.string.onboarding_field_height), stringResource(R.string.onboarding_field_height_value))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PreviewChip(stringResource(R.string.onboarding_evidence_photo))
            PreviewChip(stringResource(R.string.onboarding_evidence_voice))
            PreviewChip(stringResource(R.string.onboarding_evidence_sync))
        }
    }
}

@Composable
private fun SatellitePreviewCard(emphasised: Boolean) {
    TourCard(emphasised = emphasised) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusChip(stringResource(R.string.onboarding_satellite_plot_badge))
            Spacer(Modifier.weight(1f))
            // "Example" is sample data, so it carries the same WARNING tone the app gives a sandbox pass.
            StatusChip(stringResource(R.string.onboarding_chip_example), tone = ChipTone.WARNING)
        }
        TourPlotSketch()
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniStat(
                stringResource(R.string.onboarding_satellite_ndvi_label),
                stringResource(R.string.onboarding_satellite_ndvi_value),
                Modifier.weight(1f),
            )
            MiniStat(
                stringResource(R.string.onboarding_satellite_cloud_label),
                stringResource(R.string.onboarding_satellite_cloud_value),
                Modifier.weight(1f),
            )
            MiniStat(
                stringResource(R.string.onboarding_satellite_tiles_label),
                stringResource(R.string.onboarding_satellite_tiles_value),
                Modifier.weight(1f),
            )
        }
        MicroLabel(stringResource(R.string.onboarding_scenes_title))
        // Same five stops as the satellite screen legend, so the tour teaches the real scale.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (0 until 5).forEach { stop ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ndviLegendColor(stop)),
                )
            }
        }
        Text(
            stringResource(R.string.onboarding_scenes_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Ramp from bare ground to dense canopy: 0 = bare, 4 = dense. */
@Composable
private fun ndviLegendColor(stop: Int): Color {
    val scheme = MaterialTheme.colorScheme
    return when (stop) {
        0 -> scheme.surfaceVariant
        1 -> scheme.tertiaryContainer
        2 -> scheme.primary.copy(alpha = 0.35f)
        3 -> scheme.primary.copy(alpha = 0.65f)
        else -> scheme.primary
    }
}

@Composable
private fun VerificationPreviewCard(emphasised: Boolean) {
    TourCard(emphasised = emphasised) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.onboarding_verification_card_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StatusChip(stringResource(R.string.onboarding_chip_awaiting), tone = ChipTone.WARNING)
        }
        Text(
            stringResource(R.string.onboarding_verification_card_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CheckRow(stringResource(R.string.onboarding_check_gps))
                CheckRow(stringResource(R.string.onboarding_check_species))
                CheckRow(stringResource(R.string.onboarding_check_survival))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CheckRow(stringResource(R.string.onboarding_check_photo))
                CheckRow(stringResource(R.string.onboarding_check_height))
                CheckRow(stringResource(R.string.onboarding_check_satellite))
            }
        }
        HorizontalRule()
        MicroLabel(stringResource(R.string.onboarding_decision_preview))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PreviewChip(stringResource(R.string.onboarding_decision_approve))
            PreviewChip(stringResource(R.string.onboarding_decision_request))
        }
        MicroLabel(stringResource(R.string.onboarding_verification_also_waiting))
        Text(
            stringResource(R.string.onboarding_verification_next_items),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LedgerPreviewCard(emphasised: Boolean) {
    val events = listOf(
        stringResource(R.string.onboarding_ledger_event_saved) to
            stringResource(R.string.onboarding_ledger_event_saved_detail),
        stringResource(R.string.onboarding_ledger_event_synced) to
            stringResource(R.string.onboarding_ledger_event_synced_detail),
        stringResource(R.string.onboarding_ledger_event_decided) to
            stringResource(R.string.onboarding_ledger_event_decided_detail),
        stringResource(R.string.onboarding_ledger_event_anchored) to
            stringResource(R.string.onboarding_ledger_event_anchored_detail),
    )
    TourCard(emphasised = emphasised) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.onboarding_ledger_card_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            // Anchoring runs on testnet in this build, so the last step is shown as pending, never
            // as confirmed.
            StatusChip(stringResource(R.string.onboarding_chip_testnet), tone = ChipTone.WARNING)
        }
        events.forEachIndexed { index, (title, detail) ->
            val pending = index == events.lastIndex
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (pending) Color.Transparent else MaterialTheme.colorScheme.primary)
                            .then(
                                if (pending) {
                                    Modifier.dashedBorder(MaterialTheme.colorScheme.tertiary, 11.dp)
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!pending) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                    if (!pending) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(34.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (pending) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalRule()
        KeyValue(
            stringResource(R.string.onboarding_ledger_fingerprint),
            stringResource(R.string.onboarding_ledger_fingerprint_value),
            monospace = true,
        )
    }
}

/**
 * A stylised plot-over-scene sketch, not a map: the tour fetches no tiles, so drawing a coastline,
 * a dashed boundary and some cloud keeps the idea visual without claiming imagery that was not read.
 *
 * The caption travels with the drawing so nobody reads it as a failed map tile.
 */
@Composable
private fun TourPlotSketch() {
    val scheme = MaterialTheme.colorScheme
    val water = MaterialTheme.extendedColors.cyanContainer
    val canopy = scheme.primary
    val cloud = scheme.surfaceContainerHighest
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(MaterialTheme.shapes.small)
            .background(Brush.linearGradient(listOf(scheme.surfaceVariant, water.copy(alpha = 0.45f)))),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val coast = Path().apply {
                moveTo(0f, 0f)
                cubicTo(
                    size.width * 0.30f, size.height * 0.20f,
                    size.width * 0.05f, size.height * 0.62f,
                    size.width * 0.36f, size.height,
                )
                lineTo(0f, size.height)
                close()
            }
            drawPath(coast, color = water, alpha = 0.9f)

            val plot = Path().apply {
                moveTo(size.width * 0.44f, size.height * 0.18f)
                lineTo(size.width * 0.90f, size.height * 0.30f)
                lineTo(size.width * 0.80f, size.height * 0.84f)
                lineTo(size.width * 0.40f, size.height * 0.70f)
                close()
            }
            drawPath(plot, color = canopy, alpha = 0.16f)
            drawPath(
                plot,
                color = canopy,
                style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
            )

            val clumps = listOf(
                Triple(0.55f, 0.38f, 0.055f),
                Triple(0.66f, 0.50f, 0.070f),
                Triple(0.58f, 0.62f, 0.048f),
                Triple(0.76f, 0.44f, 0.042f),
                Triple(0.72f, 0.68f, 0.058f),
            )
            clumps.forEach { (x, y, r) ->
                drawCircle(canopy, radius = r * size.minDimension, center = Offset(x * size.width, y * size.height), alpha = 0.45f)
            }

            val clouds = listOf(
                Triple(0.24f, 0.24f, 0.11f),
                Triple(0.36f, 0.18f, 0.08f),
                Triple(0.88f, 0.74f, 0.10f),
            )
            clouds.forEach { (x, y, r) ->
                drawCircle(cloud, radius = r * size.minDimension, center = Offset(x * size.width, y * size.height), alpha = 0.70f)
            }
        }
    }
    Text(
        text = stringResource(R.string.onboarding_sketch_caption),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TourCard(emphasised: Boolean, content: @Composable ColumnScope.() -> Unit) {
    LedgerCard(
        modifier = if (emphasised) {
            Modifier.border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), MaterialTheme.shapes.medium)
        } else {
            Modifier
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (emphasised) StatusChip(stringResource(R.string.onboarding_your_stop), tone = ChipTone.POSITIVE)
            StatusChip(stringResource(R.string.onboarding_chip_example), tone = ChipTone.WARNING)
        }
        content()
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Non-interactive by design: a preview of a control, drawn as a surface so nobody taps a dead promise. */
@Composable
private fun PreviewChip(label: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CheckRow(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            Icons.Default.Check,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun HintNote(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.tertiary),
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HorizontalRule() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun TourFooter(
    page: Int,
    lastPage: Int,
    role: TourRole,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onFinish: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onBack, enabled = page > 0, modifier = Modifier.height(50.dp)) {
            Text(stringResource(R.string.common_back))
        }
        Button(
            onClick = if (page == lastPage) onFinish else onContinue,
            modifier = Modifier.weight(1f).height(50.dp),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            Text(
                text = if (page == lastPage) {
                    stringResource(role.landingLabelRes)
                } else {
                    stringResource(R.string.onboarding_continue)
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
