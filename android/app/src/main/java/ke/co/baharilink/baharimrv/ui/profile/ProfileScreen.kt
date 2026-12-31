package ke.co.baharilink.baharimrv.ui.profile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Nature
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.BuildConfig
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.UserRole
import ke.co.baharilink.baharimrv.data.local.roleFromCode
import ke.co.baharilink.baharimrv.data.remote.IdentityProfileDto
import ke.co.baharilink.baharimrv.data.remote.LinkedPlatformDto
import ke.co.baharilink.baharimrv.ui.auth.AuthViewModel
import ke.co.baharilink.baharimrv.ui.components.BahariMrvIcon
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.NavyLedgerCard
import ke.co.baharilink.baharimrv.ui.components.ShimmerBox
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.resolve

@Composable
fun ProfileScreen(
    authViewModel: AuthViewModel,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by authViewModel.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var linkToUnlink by remember { mutableStateOf<LinkedPlatformDto?>(null) }
    var showRecoverDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Profile Header — flat surface, one hairline, the session's own initials
        item {
            ProfileHeader(session = session)
        }

        // Quick stats — the ledger row the rest of the app uses, read as part of the identity block
        item {
            when (val identity = state.identity) {
                is LoadState.Success -> QuickStatsLedger(identity.data)
                // The stats used to vanish while loading; a placeholder keeps the row's footprint.
                LoadState.Loading -> QuickStatsSkeleton()
                else -> Unit
            }
        }

        // Planting Impact Section — P2 wireframe
        item { GroupHeading(stringResource(R.string.prof_heading_impact)) }
        item {
            when (val identity = state.identity) {
                is LoadState.Success -> PlantingImpactCard(identity.data)
                LoadState.Loading -> GroupSheetSkeleton(rows = 3)
                else -> Unit
            }
        }

        // Alert messages
        state.message?.let { message -> item { AlertCard(message.resolve(), isError = false) } }
        state.warning?.let { warning -> item { AlertCard(warning.resolve(), isError = false) } }
        state.error?.let { error -> item { AlertCard(error.resolve(), isError = true) } }

        // Identity Section
        item { GroupHeading(stringResource(R.string.prof_heading_identity)) }
        when (val identity = state.identity) {
            LoadState.Loading -> item { IdentitySkeleton() }
            is LoadState.Error -> item { ErrorState(identity.text, viewModel::load) }
            is LoadState.Success -> item {
                EnhancedIdentityCard(
                    profile = identity.data,
                    working = state.working,
                    viewModel = viewModel,
                    onRecoverClick = { showRecoverDialog = true },
                )
            }
            null -> item {
                EmptyState(
                    stringResource(R.string.prof_empty_identity_title),
                    stringResource(R.string.prof_empty_identity_detail),
                )
            }
        }

        // Linked Platforms Section
        item { GroupHeading(stringResource(R.string.prof_heading_platforms)) }
        when (val links = state.links) {
            LoadState.Loading -> item { GroupSheetSkeleton(rows = 2) }
            is LoadState.Error -> item { ErrorState(links.text, viewModel::load) }
            is LoadState.Success -> {
                if (links.data.isEmpty()) {
                    item {
                        EmptyState(
                            stringResource(R.string.prof_empty_links_title),
                            stringResource(R.string.prof_empty_links_detail),
                            stringResource(R.string.prof_empty_links_action),
                            authViewModel::startJahaziLink
                        )
                    }
                } else {
                    // One sheet, one hairline-separated row per link, so two links scan as a list.
                    item {
                        GroupSheet {
                            links.data.forEachIndexed { index, link ->
                                PlatformLinkRow(
                                    link = link,
                                    working = state.working,
                                    divider = index > 0,
                                    onUnlinkClick = { linkToUnlink = it },
                                    onRefreshClick = viewModel::refreshLinks,
                                )
                            }
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = authViewModel::startJahaziLink,
                            enabled = authViewModel.configured && !state.working,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.prof_action_link_another))
                        }
                    }
                }
            }
            null -> Unit
        }
        
        // Confirmation password used for step-up actions (including SSO-only accounts)
        item { GroupHeading(stringResource(R.string.prof_heading_security)) }
        item {
            ConfirmationPasswordCard(
                working = state.working,
                onSetPassword = { showPasswordDialog = true },
            )
        }

        // Settings & Information Section
        item { GroupHeading(stringResource(R.string.prof_heading_settings)) }
        item {
            SettingsSection(
                onPrivacyClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://baharilink.co.ke/privacy")))
                },
                onTermsClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://baharilink.co.ke/terms")))
                },
                onAboutClick = {
                    // Show about dialog
                }
            )
        }
        item { AppSettingsSection() }

        // App Information
        item {
            AppInfoCard()
        }
        
        // Sign Out
        item {
            // Weight change only: an outlined danger button. Same label, same icon, same callback,
            // and still no confirmation dialog — that asymmetry with unlinking is a filed finding.
            OutlinedButton(
                onClick = authViewModel::signOut,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                    containerColor = Color.Transparent,
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.Default.ExitToApp, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.prof_sign_out), fontWeight = FontWeight.SemiBold)
            }
        }
        
        // Powered by BahariLink
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BahariMrvIcon(size = 16.dp)
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    stringResource(R.string.common_powered_by) + " ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "BahariLink",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    linkToUnlink?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!state.working) linkToUnlink = null },
            title = { Text(stringResource(R.string.prof_dialog_unlink_title, target.platform)) },
            text = {
                Text(stringResource(R.string.prof_dialog_unlink_body, target.platform))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.unlinkPlatform(target)
                        linkToUnlink = null
                    },
                    enabled = !state.working,
                ) { Text(stringResource(R.string.prof_unlink), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { linkToUnlink = null }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        )
    }

    if (showRecoverDialog) {
        var recoveryPassword by remember { mutableStateOf("") }
        fun closeRecover() {
            recoveryPassword = ""
            showRecoverDialog = false
        }
        AlertDialog(
            onDismissRequest = { closeRecover() },
            title = { Text(stringResource(R.string.prof_action_recover_identity)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.prof_recover_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(R.string.prof_recover_sso_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            closeRecover()
                            showPasswordDialog = true
                        },
                    ) { Text(stringResource(R.string.prof_action_set_local_password)) }
                    OutlinedTextField(
                        value = recoveryPassword,
                        onValueChange = { recoveryPassword = it },
                        label = { Text(stringResource(R.string.prof_field_account_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val password = recoveryPassword
                        closeRecover()
                        viewModel.recoverIdentity(password)
                    },
                    enabled = !state.working && recoveryPassword.isNotBlank(),
                ) {
                    Text(
                        if (state.working) stringResource(R.string.cred_btn_working)
                        else stringResource(R.string.prof_action_recover_identity),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { closeRecover() }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        )
    }

    if (showPasswordDialog) {
        var currentPassword by remember { mutableStateOf("") }
        var newPassword by remember { mutableStateOf("") }
        var confirmNewPassword by remember { mutableStateOf("") }
        val lengthValid = newPassword.length in 12..128
        val matches = newPassword == confirmNewPassword
        fun closePasswordDialog() {
            currentPassword = ""
            newPassword = ""
            confirmNewPassword = ""
            showPasswordDialog = false
        }
        AlertDialog(
            onDismissRequest = { closePasswordDialog() },
            title = { Text(stringResource(R.string.prof_dialog_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.prof_password_purpose),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it },
                        label = { Text(stringResource(R.string.prof_field_current_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text(stringResource(R.string.prof_field_new_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = newPassword.isNotEmpty() && !lengthValid,
                        supportingText = {
                            if (newPassword.isNotEmpty() && !lengthValid) {
                                Text(stringResource(R.string.prof_err_password_range))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmNewPassword,
                        onValueChange = { confirmNewPassword = it },
                        label = { Text(stringResource(R.string.prof_field_confirm_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = confirmNewPassword.isNotEmpty() && !matches,
                        supportingText = {
                            if (confirmNewPassword.isNotEmpty() && !matches) {
                                Text(stringResource(R.string.prof_err_passwords_mismatch))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val current = currentPassword
                        val next = newPassword
                        closePasswordDialog()
                        viewModel.setConfirmationPassword(current, next)
                    },
                    enabled = !state.working && lengthValid && matches,
                ) { Text(stringResource(R.string.prof_action_save_password)) }
            },
            dismissButton = {
                TextButton(onClick = { closePasswordDialog() }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        )
    }
}

@Composable
private fun PlantingImpactCard(identity: IdentityProfileDto) {
    // IdentityProfileDto carries no personal seedling/survival totals, and no personal
    // impact endpoint exists; state that honestly rather than rendering "—" or fake zeros.
    val fieldMonitorCap = identity.roleCapabilities.find {
        roleFromCode(it.role) == UserRole.Monitor
    }
    val fieldMonitorActive = fieldMonitorCap?.status.equals("active", ignoreCase = true)

    // One sheet, hairline-separated rows, the disclaimer as the closing note. The tones below are the
    // shipped literals and are deliberately left alone: stateTone("ON_DEVICE") is WARNING while the
    // "on device" row ships NEUTRAL, and that divergence is a filed finding, not a silent fix.
    GroupSheet {
        Column(modifier = Modifier.fillMaxWidth().sheetRow(divider = false)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.prof_impact_not_published),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        ImpactRow(
            icon = Icons.Default.SatelliteAlt,
            label = stringResource(R.string.prof_impact_label_autonomous),
            value = stringResource(R.string.prof_impact_value_corroborated),
            detail = stringResource(R.string.prof_impact_detail_satellite),
            tone = ChipTone.POSITIVE,
        )

        ImpactRow(
            icon = Icons.Default.Nature,
            label = stringResource(R.string.prof_impact_label_manual),
            value = stringResource(R.string.prof_impact_value_on_device),
            detail = stringResource(R.string.prof_impact_detail_field),
            tone = ChipTone.NEUTRAL,
        )

        ImpactRow(
            icon = Icons.Default.Verified,
            label = stringResource(R.string.onboarding_step_verification_eyebrow),
            value = if (fieldMonitorActive) stringResource(R.string.prof_impact_value_active_monitor)
            else stringResource(R.string.prof_impact_value_unverified),
            detail = stringResource(R.string.prof_impact_detail_attested),
            tone = if (fieldMonitorActive) ChipTone.POSITIVE else ChipTone.WARNING,
        )

        Column(modifier = Modifier.fillMaxWidth().sheetRow(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.prof_impact_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A row of the impact sheet: label and provenance on the left, the shipped tone pill on the right. */
@Composable
private fun ImpactRow(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    tone: ChipTone,
) {
    Row(
        modifier = Modifier.fillMaxWidth().sheetRow(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp).padding(top = 2.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusChip(value, tone = tone)
    }
}

/**
 * The header is a flat sheet with one hairline, not a gradient card: it states who is signed in and
 * nothing more. The avatar carries the initials the session already holds — the generic person icon
 * stays only when there is no name to take initials from, because inventing a name here would be a
 * claim about the account rather than a style choice.
 */
@Composable
private fun ProfileHeader(session: ke.co.baharilink.baharimrv.data.local.SessionMetadata?) {
    val name = session?.displayName?.trim().orEmpty()
    // Resolved above the call: ifEmpty takes a plain lambda, which is not a composition.
    val fallbackName = stringResource(R.string.prof_default_user_name)
    GroupSheet {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (name.isEmpty()) {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        initialsOf(name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // User info
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    name.ifEmpty { fallbackName },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            session?.role?.replace("_", " ")?.uppercase() ?: stringResource(R.string.prof_role_unavailable),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        stringResource(
                            R.string.prof_signed_in_via,
                            session?.issuer ?: stringResource(R.string.prof_value_unknown),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/** First letters of the first two name parts — the same reading the design frames use ("AT"). */
private fun initialsOf(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

/**
 * Quick stats as the ledger row the rest of the app uses: three weighted cells under one hairline
 * shell, sitting directly beneath the header so the three numbers read as part of the identity block.
 *
 * The colour rule is the shipped one — `primary` while the status reads active, `error` otherwise —
 * and the two counts stay `onSurface`, because a count is not a verdict.
 */
@Composable
private fun QuickStatsLedger(identity: IdentityProfileDto) {
    GroupSheet {
        // Intrinsic height so the cell rules run the full height of the row, not just the tallest text.
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
            LedgerStatCell(
                label = stringResource(R.string.plant_label_status),
                value = identity.status.uppercase(),
                modifier = Modifier.weight(1f),
                divider = false,
                valueColor = if (identity.status.equals("active", ignoreCase = true))
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.error
            )
            LedgerStatCell(
                label = stringResource(R.string.prof_label_platforms),
                value = "${identity.linkedPlatforms.size}",
                modifier = Modifier.weight(1f),
            )
            LedgerStatCell(
                label = stringResource(R.string.prof_label_capabilities),
                value = "${identity.roleCapabilities.size}",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LedgerStatCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    divider: Boolean = true,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(modifier = modifier.fillMaxHeight()) {
        if (divider) {
            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

/** Same three-cell footprint as [QuickStatsLedger], so the row does not appear from nothing. */
@Composable
private fun QuickStatsSkeleton() {
    GroupSheet {
        Row(modifier = Modifier.fillMaxWidth()) {
            repeat(3) {
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShimmerBox(Modifier.fillMaxWidth(0.5f).height(10.dp))
                    ShimmerBox(Modifier.fillMaxWidth(0.72f).height(18.dp))
                }
            }
        }
    }
}

/**
 * Placeholder shaped like the sheet it stands in for — a card with hairline-separated rows, not a
 * generic stack of lines, so a skeleton says which section is loading.
 */
@Composable
private fun GroupSheetSkeleton(rows: Int) {
    GroupSheet {
        repeat(rows) { index ->
            Row(modifier = Modifier.fillMaxWidth().sheetRow(divider = index > 0)) {
                ShimmerBox(Modifier.size(20.dp), CircleShape)
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShimmerBox(Modifier.fillMaxWidth(if (index == rows - 1) 0.6f else 0.85f).height(12.dp))
                    ShimmerBox(Modifier.fillMaxWidth(0.45f).height(10.dp))
                }
            }
        }
    }
}

/** Placeholder in the certificate's own silhouette: navy shell, four definition rows, a footer line. */
@Composable
private fun IdentitySkeleton() {
    NavyLedgerCard {
        ShimmerBox(Modifier.fillMaxWidth(0.5f).height(14.dp))
        repeat(4) { index ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBox(Modifier.weight(1f).height(12.dp))
                ShimmerBox(Modifier.weight(1.35f).height(12.dp))
            }
        }
        ShimmerBox(Modifier.fillMaxWidth(0.75f).height(10.dp))
    }
}

@Composable
private fun AlertCard(message: String, isError: Boolean) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isError)
                MaterialTheme.colorScheme.errorContainer
            else
                MaterialTheme.colorScheme.primaryContainer
        ),
        border = BorderStroke(
            1.dp,
            if (isError)
                MaterialTheme.colorScheme.error
            else
                MaterialTheme.colorScheme.primary
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = if (isError)
                    MaterialTheme.colorScheme.error
                else
                    MaterialTheme.colorScheme.primary
            )
            Text(
                message,
                color = if (isError)
                    MaterialTheme.colorScheme.onErrorContainer
                else
                    MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** Navy ink for the identity certificate, matching the proof panels on Wallet and the activity report. */
private val IdentityValue = Color(0xFFDFF2FB)
private val IdentityKey = Color(0xFF93B4C9)
private val IdentityMuted = Color(0xFF8FB2CB)
private val IdentityRule = Color(0xFF2A4356)
private val IdentityMint = Color(0xFF7FD8BD)

@Composable
private fun EnhancedIdentityCard(
    profile: IdentityProfileDto,
    working: Boolean,
    viewModel: ProfileViewModel,
    onRecoverClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // A DID, an address and a custody reference are proof objects, so the block takes the navy
        // certificate treatment the rest of the proof surfaces use instead of looking like settings.
        NavyLedgerCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = IdentityMint
                )
                Text(
                    stringResource(R.string.prof_identity_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(profile.status, tone = stateTone(profile.status))
            }

            // Network badge — same label the shipped card prints, in the certificate's own ink.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = IdentityMint
                )
                Text(
                    chainNetworkLabel(profile.network),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = IdentityKey
                )
            }

            HorizontalDivider(color = IdentityRule, thickness = 1.dp)

            // Identity details
            IdentityDetailRow(
                stringResource(R.string.prof_label_did),
                profile.did ?: stringResource(R.string.prof_value_not_provisioned),
            )
            IdentityDetailRow(
                stringResource(R.string.prof_label_wallet_address),
                profile.address ?: stringResource(R.string.prof_value_not_provisioned),
            )
            IdentityDetailRow(
                stringResource(R.string.prof_label_did_document),
                profile.didDocumentReference ?: stringResource(R.string.home_value_unavailable),
                isClickable = profile.didDocumentReference != null,
            )
            IdentityDetailRow(
                stringResource(R.string.prof_label_key_custody),
                profile.keyCustodyReference ?: stringResource(R.string.home_value_unavailable),
            )

            // Security notice — the custody statement belongs on the certificate it describes.
            HorizontalDivider(color = IdentityRule, thickness = 1.dp)
            Text(
                stringResource(R.string.prof_keys_custody_note),
                style = MaterialTheme.typography.bodySmall,
                color = IdentityMuted
            )
        }

        // A provisioning error is a WARNING notice under the certificate, not body copy inside it:
        // status and provisioningError are independent server fields, so an active pill and a failed
        // anchor can both be true at once. The interpolated message is the shipped one, unchanged.
        profile.provisioningError?.let {
            WarningNotice(stringResource(R.string.prof_warning_provisioning_error, it))
        }

        // Error or action
        if (!profile.status.equals("active", ignoreCase = true)) {
            Button(
                onClick = viewModel::retryProvisioning,
                enabled = !working,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(
                    if (working) stringResource(R.string.prof_retrying_provisioning)
                    else stringResource(R.string.prof_action_retry_provisioning),
                )
            }
        }
        OutlinedButton(
            onClick = onRecoverClick,
            enabled = !working,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(stringResource(R.string.prof_action_recover_identity))
        }

        // Role capabilities
        if (profile.roleCapabilities.isNotEmpty()) {
            profile.roleCapabilities.forEach { capability ->
                RoleCapabilityCard(capability)
            }
        }
    }
}

/** Notice in the WARNING tone the app already uses for non-live data: tertiary container, tertiary rule. */
@Composable
private fun WarningNotice(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f))
            .border(
                BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)),
                MaterialTheme.shapes.small
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.tertiary
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * A definition row on the certificate: key on the left, value on the right in mono.
 *
 * `isClickable` colours the value as a link and nothing else — there is no `onClick` on this function
 * and none is added here, which is the filed finding about the DID Document row.
 */
@Composable
private fun IdentityDetailRow(label: String, value: String, isClickable: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = IdentityKey,
            modifier = Modifier.weight(1f)
        )
        Text(
            value.take(60) + if (value.length > 60) "…" else "",
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (value.startsWith("did:") || value.contains(":")) FontFamily.Monospace else FontFamily.Default,
            color = if (isClickable) IdentityMint else IdentityValue,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.35f)
        )
    }
}

@Composable
private fun RoleCapabilityCard(capability: ke.co.baharilink.baharimrv.data.remote.RoleCapabilityDto) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.VerifiedUser,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    capability.role.replace("_", " ").uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                capability.reference?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            StatusChip(capability.status, tone = stateTone(capability.status))
        }
    }
}

/**
 * One link, one row of the connected-platforms sheet: platform and status pill on the first line,
 * issuer and the real formatted date beneath it. Every control the card had is kept — the disabled
 * Unlink plus its inline explanation, and the disappearance of Unlink entirely once a link is revoked.
 */
@Composable
private fun PlatformLinkRow(
    link: LinkedPlatformDto,
    working: Boolean,
    divider: Boolean,
    onUnlinkClick: (LinkedPlatformDto) -> Unit,
    onRefreshClick: () -> Unit,
) {
    val isRevokedOrUnlinked = link.status.equals("revoked", ignoreCase = true) ||
        link.status.equals("unlinked", ignoreCase = true)
    Column(modifier = Modifier.fillMaxWidth().sheetRow(divider)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Link,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                link.platform,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            StatusChip(link.status, tone = stateTone(link.status))
        }
        Text(
            stringResource(R.string.prof_issuer_line, link.issuer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            stringResource(R.string.prof_linked_line, formatInstant(link.linkedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!isRevokedOrUnlinked) {
            Spacer(modifier = Modifier.height(8.dp))
            if (link.id.isNullOrBlank()) {
                Text(
                    stringResource(R.string.prof_link_id_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onRefreshClick, enabled = !working) { Text(stringResource(R.string.prof_action_refresh_links)) }
            }
            OutlinedButton(
                onClick = { onUnlinkClick(link) },
                enabled = !working && !link.id.isNullOrBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(stringResource(R.string.prof_action_unlink_platform, link.platform)) }
        }
    }
}

@Composable
private fun ConfirmationPasswordCard(working: Boolean, onSetPassword: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    stringResource(R.string.prof_heading_confirmation_password),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                stringResource(R.string.prof_password_purpose),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onSetPassword,
                enabled = !working,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(stringResource(R.string.prof_action_set_change_password)) }
        }
    }
}

@Composable
private fun SettingsSection(
    onPrivacyClick: () -> Unit,
    onTermsClick: () -> Unit,
    onAboutClick: () -> Unit
) {
    GroupSheet {
        SettingsItem(
            icon = Icons.Default.Policy,
            title = stringResource(R.string.prof_settings_privacy_title),
            subtitle = stringResource(R.string.prof_settings_privacy_subtitle),
            trailingIcon = Icons.Default.OpenInNew,
            divider = false,
            onClick = onPrivacyClick
        )
        SettingsItem(
            icon = Icons.Default.Info,
            title = stringResource(R.string.prof_settings_terms_title),
            subtitle = stringResource(R.string.prof_settings_terms_subtitle),
            trailingIcon = Icons.Default.OpenInNew,
            onClick = onTermsClick
        )
        SettingsItem(
            icon = Icons.Default.Info,
            title = stringResource(R.string.prof_settings_about_title),
            subtitle = stringResource(R.string.prof_settings_about_subtitle),
            trailingIcon = Icons.Default.ChevronRight,
            onClick = onAboutClick
        )
    }
}

/**
 * The two rows that fire `Intent.ACTION_VIEW` end in the external-link glyph; About BahariMRV keeps a
 * chevron even though its lambda is an empty stub, because the mismatch is the filed finding. What each
 * row opens is unchanged.
 */
@Composable
private fun SettingsItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailingIcon: ImageVector,
    divider: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .sheetRow(divider),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = trailingIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AppInfoCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BahariMrvIcon(size = 32.dp)
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.prof_app_tagline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Text(
                stringResource(R.string.prof_version_line, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace
            )
            Text(
                stringResource(R.string.prof_app_info_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
