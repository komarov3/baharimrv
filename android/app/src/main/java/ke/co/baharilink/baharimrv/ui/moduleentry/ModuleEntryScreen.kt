package ke.co.baharilink.baharimrv.ui.moduleentry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nature
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.BahariButton
import ke.co.baharilink.baharimrv.ui.components.BahariButtonVariant
import ke.co.baharilink.baharimrv.ui.components.BahariStatusPill
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.theme.BahariGradients

@Composable
fun ModuleEntryScreen(
    viewModel: ModuleEntryViewModel = hiltViewModel(),
    onSignIn: () -> Unit,
    onJoinMonitor: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session = state.session
    val restoring = state.loading && session == null
    val signedIn = session != null && session.isAuthenticated

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Signed in there is no hero card left to carry the module name, so the bar does.
            if (signedIn && !restoring) {
                BahariAppBar(title = stringResource(R.string.entry_module_name))
            }

            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (restoring) {
                    LoadingState(stringResource(R.string.shell_loading_restoring_session))
                } else {
                    if (!signedIn) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                            shape = MaterialTheme.shapes.extraLarge,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BahariGradients.hero)
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Nature,
                                    contentDescription = stringResource(R.string.entry_module_name),
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.16f))
                                        .padding(14.dp),
                                    tint = Color.White,
                                )
                                Text(
                                    text = stringResource(R.string.entry_module_name),
                                    style = MaterialTheme.typography.displaySmall.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                    ),
                                )
                                Text(
                                    text = stringResource(R.string.entry_tagline),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = Color.White.copy(alpha = 0.85f),
                                    ),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }

                        androidx.compose.foundation.layout.Spacer(
                            modifier = Modifier.weight(1f)
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            BahariButton(
                                onClick = onSignIn,
                                variant = BahariButtonVariant.GREEN,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.entry_sign_in_blue_id),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    )
                                }
                            }
                            BahariButton(
                                onClick = onJoinMonitor,
                                variant = BahariButtonVariant.OUTLINED,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.entry_join_monitor),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.entry_same_account),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    } else {
                        // The role pill is the one line here that stays raw: it prints the wire code
                        // ("independent_verifier") through session.role.replaceFirstChar { it.uppercase() },
                        // and role codes are protocol values, not copy. The ledger line beside it is the
                        // app's own sentence and now comes from entry_ledger_sandbox.
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GroupSheet {
                                Column(modifier = Modifier.sheetRow(divider = false)) {
                                    GroupHeading(stringResource(R.string.entry_heading_shared_identity))
                                    Text(
                                        text = stringResource(R.string.entry_shared_identity_body),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().sheetRow(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.entry_label_network),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    StatusChip(
                                        text = chainNetworkLabel(state.network),
                                        tone = if (state.network.equals("sandbox", ignoreCase = true)) ChipTone.WARNING else ChipTone.POSITIVE,
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth().sheetRow()) {
                                    StatusChip(
                                        text = stringResource(R.string.onboarding_step_role_eyebrow) + ": " + session.role.replaceFirstChar { it.uppercase() },
                                        tone = ChipTone.NEUTRAL,
                                    )
                                }
                            }
                            TextButton(onClick = onSignIn) {
                                Text(text = stringResource(R.string.entry_open_dashboard))
                            }
                        }
                    }

                    if (state.error != null) {
                        ErrorState(message = state.error!!, onRetry = viewModel::retry)
                    }
                }
            }
        }
    }
}
