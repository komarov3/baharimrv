package ke.co.baharilink.baharimrv.ui.profile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.BuildConfig
import ke.co.baharilink.baharimrv.data.remote.IdentityProfileDto
import ke.co.baharilink.baharimrv.data.remote.LinkedPlatformDto
import ke.co.baharilink.baharimrv.ui.auth.AuthViewModel
import ke.co.baharilink.baharimrv.ui.components.BahariMrvIcon
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.SectionHeader
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.stateTone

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
        // Profile Header with Avatar
        item {
            ProfileHeader(session = session)
        }
        
        // Quick Stats Card
        item {
            when (val identity = state.identity) {
                is LoadState.Success -> QuickStatsCard(identity.data)
                else -> Unit
            }
        }

        // Planting Impact Section — P2 wireframe
        item { SectionHeader("My planting impact") }
        item {
            when (val identity = state.identity) {
                is LoadState.Success -> PlantingImpactCard(identity.data)
                LoadState.Loading -> SkeletonCard()
                else -> Unit
            }
        }

        // Alert messages
        state.message?.let { item { AlertCard(it, isError = false) } }
        state.warning?.let { item { AlertCard(it, isError = false) } }
        state.error?.let { item { AlertCard(it, isError = true) } }

        // Identity Section
        item { SectionHeader("Blockchain Identity") }
        when (val identity = state.identity) {
            LoadState.Loading -> item { SkeletonCard(lines = 4) }
            is LoadState.Error -> item { ErrorState(identity.message, viewModel::load) }
            is LoadState.Success -> item {
                EnhancedIdentityCard(
                    profile = identity.data,
                    working = state.working,
                    viewModel = viewModel,
                    onRecoverClick = { showRecoverDialog = true },
                )
            }
            null -> item { EmptyState("No identity loaded", "Your IOTA identity will appear here.") }
        }
        
        // Linked Platforms Section
        item { SectionHeader("Connected Platforms") }
        when (val links = state.links) {
            LoadState.Loading -> item { SkeletonCard(lines = 2) }
            is LoadState.Error -> item { ErrorState(links.message, viewModel::load) }
            is LoadState.Success -> {
                if (links.data.isEmpty()) {
                    item {
                        EmptyState(
                            "No linked platforms",
                            "Connect other BahariLink platforms to your account",
                            "Link Jahazi",
                            authViewModel::startJahaziLink
                        )
                    }
                } else {
                    items(links.data) { link ->
                        EnhancedLinkCard(
                            link = link,
                            working = state.working,
                            onUnlinkClick = { linkToUnlink = it },
                            onRefreshClick = viewModel::refreshLinks,
                        )
                    }
                    item {
                        OutlinedButton(
                            onClick = authViewModel::startJahaziLink,
                            enabled = authViewModel.configured && !state.working,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Link another platform")
                        }
                    }
                }
            }
            null -> Unit
        }
        
        // Confirmation password used for step-up actions (including SSO-only accounts)
        item { SectionHeader("Security & confirmation") }
        item {
            ConfirmationPasswordCard(
                working = state.working,
                onSetPassword = { showPasswordDialog = true },
            )
        }

        // Settings & Information Section
        item { SectionHeader("Settings & Information") }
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
            Button(
                onClick = authViewModel::signOut,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Icon(Icons.Default.ExitToApp, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sign out", fontWeight = FontWeight.SemiBold)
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
                    "Powered by ",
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
            title = { Text("Unlink ${target.platform}?") },
            text = {
                Text("Unlink ${target.platform}? This revokes linked grants and signs out that connection. Your local account and MRV data are unchanged.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.unlinkPlatform(target)
                        linkToUnlink = null
                    },
                    enabled = !state.working,
                ) { Text("Unlink", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { linkToUnlink = null }) { Text("Cancel") }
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
            title = { Text("Recover identity") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Custodial key recovery resumes your existing identity reference on the server. It does not create a new seed phrase or ask for a mnemonic, and private keys never leave server custody.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Signed in with SSO? Set a local confirmation password below first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            closeRecover()
                            showPasswordDialog = true
                        },
                    ) { Text("Set local confirmation password") }
                    OutlinedTextField(
                        value = recoveryPassword,
                        onValueChange = { recoveryPassword = it },
                        label = { Text("Account password") },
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
                ) { Text(if (state.working) "Working…" else "Recover identity") }
            },
            dismissButton = {
                TextButton(onClick = { closeRecover() }) { Text("Cancel") }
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
            title = { Text("Set / change local password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Used to confirm transfers, purchases, retirements, identity recovery and verifier decisions. SSO accounts can set one here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it },
                        label = { Text("Current password (leave blank if SSO-only account has none)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text("New password (12–128 characters)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = newPassword.isNotEmpty() && !lengthValid,
                        supportingText = {
                            if (newPassword.isNotEmpty() && !lengthValid) {
                                Text("Password must be between 12 and 128 characters.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmNewPassword,
                        onValueChange = { confirmNewPassword = it },
                        label = { Text("Confirm new password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = confirmNewPassword.isNotEmpty() && !matches,
                        supportingText = {
                            if (confirmNewPassword.isNotEmpty() && !matches) {
                                Text("Passwords do not match.")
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
                ) { Text("Save password") }
            },
            dismissButton = {
                TextButton(onClick = { closePasswordDialog() }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PlantingImpactCard(identity: IdentityProfileDto) {
    // IdentityProfileDto carries no personal seedling/survival totals, and no personal
    // impact endpoint exists; state that honestly rather than rendering "—" or fake zeros.
    val fieldMonitorCap = identity.roleCapabilities.find {
        it.role.equals("field_monitor", ignoreCase = true)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = MaterialTheme.shapes.small,
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Personal impact metrics are not yet published by the server",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            HorizontalDivider()

            // ── satellite corroboration ───────────────────────────────────
            ImpactRow(
                icon = Icons.Default.SatelliteAlt,
                label = "Autonomous monitoring",
                value = "corroborated",
                detail = "Sentinel-2 / Planet NDVI matched to plots",
                tone = ChipTone.POSITIVE,
            )

            // ── manual field visits ───────────────────────────────────────
            ImpactRow(
                icon = Icons.Default.Nature,
                label = "Manual field visits",
                value = "on device",
                detail = "GPS · photos · voice · signed by Blue ID",
                tone = ChipTone.NEUTRAL,
            )

            // ── verification status ───────────────────────────────────────
            ImpactRow(
                icon = Icons.Default.Verified,
                label = "Verification",
                value = if (fieldMonitorCap?.status.equals("active", ignoreCase = true))
                    "active monitor" else "unverified",
                detail = "Manager-attested · pending independent audit",
                tone = if (fieldMonitorCap?.status.equals("active", ignoreCase = true))
                    ChipTone.POSITIVE else ChipTone.WARNING,
            )

            // ── disclaimer ────────────────────────────────────────────────
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.small,
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Counts come from field-visit records — never claims. NDVI corroborates, does not replace, field evidence.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImpactRow(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    tone: ChipTone,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun ProfileHeader(session: ke.co.baharilink.baharimrv.data.local.SessionMetadata?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.2f)
                        )
                    )
                )
                .padding(20.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Avatar with gradient border
                Box(
                    modifier = Modifier.size(72.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(72.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.AccountCircle,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                
                // User info
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        session?.displayName?.ifBlank { "BahariMRV User" } ?: "BahariMRV User",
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
                                session?.role?.replace("_", " ")?.uppercase() ?: "ROLE UNAVAILABLE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Text(
                        "Signed in via ${session?.issuer ?: "Unknown"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickStatsCard(identity: IdentityProfileDto) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            QuickStatItem(
                icon = Icons.Default.Verified,
                label = "Status",
                value = identity.status.uppercase(),
                valueColor = if (identity.status.equals("active", ignoreCase = true))
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.error
            )
            
            VerticalDivider()
            
            QuickStatItem(
                icon = Icons.Default.Link,
                label = "Platforms",
                value = "${identity.linkedPlatforms.size}",
                valueColor = MaterialTheme.colorScheme.onSurface
            )
            
            VerticalDivider()
            
            QuickStatItem(
                icon = Icons.Default.VerifiedUser,
                label = "Capabilities",
                value = "${identity.roleCapabilities.size}",
                valueColor = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun QuickStatItem(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun VerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(60.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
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

@Composable
private fun EnhancedIdentityCard(
    profile: IdentityProfileDto,
    working: Boolean,
    viewModel: ProfileViewModel,
    onRecoverClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "IOTA Identity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(profile.status, tone = stateTone(profile.status))
            }
            
            HorizontalDivider()
            
            // Network badge
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.small
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Verified,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        chainNetworkLabel(profile.network),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            
            // Identity details
            IdentityDetailRow("DID", profile.did ?: "Not provisioned")
            IdentityDetailRow("Wallet Address", profile.address ?: "Not provisioned")
            IdentityDetailRow("DID Document", profile.didDocumentReference ?: "Unavailable", isClickable = profile.didDocumentReference != null)
            IdentityDetailRow("Key Custody", profile.keyCustodyReference ?: "Unavailable")
            
            // Security notice
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.small
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Keys remain in secure server custody. This device never accesses private keys or mnemonics.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            // Error or action
            profile.provisioningError?.let {
                Text(
                    "Provisioning error: $it",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            
            if (!profile.status.equals("active", ignoreCase = true)) {
                Button(
                    onClick = viewModel::retryProvisioning,
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (working) "Retrying provisioning…" else "Retry identity provisioning")
                }
            }
            OutlinedButton(
                onClick = onRecoverClick,
                enabled = !working,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("Recover identity")
            }
        }
    }
    
    // Role capabilities
    if (profile.roleCapabilities.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        profile.roleCapabilities.forEach { capability ->
            RoleCapabilityCard(capability)
        }
    }
}

@Composable
private fun IdentityDetailRow(label: String, value: String, isClickable: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            value.take(60) + if (value.length > 60) "…" else "",
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (value.startsWith("did:") || value.contains(":")) FontFamily.Monospace else FontFamily.Default,
            color = if (isClickable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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

@Composable
private fun EnhancedLinkCard(
    link: LinkedPlatformDto,
    working: Boolean,
    onUnlinkClick: (LinkedPlatformDto) -> Unit,
    onRefreshClick: () -> Unit,
) {
    val isRevokedOrUnlinked = link.status.equals("revoked", ignoreCase = true) ||
        link.status.equals("unlinked", ignoreCase = true)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        link.platform,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Issuer: ${link.issuer}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Linked ${formatInstant(link.linkedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusChip(link.status, tone = stateTone(link.status))
            }
            if (!isRevokedOrUnlinked) {
                Spacer(modifier = Modifier.height(8.dp))
                if (link.id.isNullOrBlank()) {
                    Text(
                        "Server link ID is unavailable; refresh to update linked platforms before unlinking.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onRefreshClick, enabled = !working) { Text("Refresh links") }
                }
                OutlinedButton(
                    onClick = { onUnlinkClick(link) },
                    enabled = !working && !link.id.isNullOrBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Unlink ${link.platform}") }
            }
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
                Text("Confirmation password", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "Used to confirm transfers, purchases, retirements, identity recovery and verifier decisions. SSO accounts can set one here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onSetPassword,
                enabled = !working,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text("Set / change password") }
        }
    }
}

@Composable
private fun SettingsSection(
    onPrivacyClick: () -> Unit,
    onTermsClick: () -> Unit,
    onAboutClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column {
            SettingsItem(
                icon = Icons.Default.Policy,
                title = "Privacy Policy",
                subtitle = "View our data handling practices",
                onClick = onPrivacyClick
            )
            HorizontalDivider()
            SettingsItem(
                icon = Icons.Default.Info,
                title = "Terms of Service",
                subtitle = "Platform terms and conditions",
                onClick = onTermsClick
            )
            HorizontalDivider()
            SettingsItem(
                icon = Icons.Default.Info,
                title = "About BahariMRV",
                subtitle = "Version and platform information",
                onClick = onAboutClick
            )
        }
    }
}

@Composable
private fun SettingsItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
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
            imageVector = Icons.Default.ChevronRight,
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
                "BahariMRV",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Conservation Operations & Verification",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Text(
                "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace
            )
            Text(
                "IOTA Testnet • Field Evidence • Independent Verification",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
