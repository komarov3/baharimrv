package ke.co.baharilink.baharimrv.ui.auth

import androidx.compose.foundation.BorderStroke
import ke.co.baharilink.baharimrv.ui.resolve
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.components.BahariMrvLogo
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.SelectChip

/**
 * Registration roles are sent as the codes the server validates; only the short names are labels,
 * and they are resource ids so the language switch can translate them. The codes stay literal.
 */
private val registrationRoles = listOf(
    "field_monitor" to R.string.onboarding_role_monitor,
    "project_manager" to R.string.onboarding_role_manager,
    "independent_verifier" to R.string.onboarding_role_verifier,
    "carbon_buyer" to R.string.onboarding_role_buyer,
)

/**
 * The screen's original `surface → surfaceVariant.copy(alpha = .3)` ramp, blended once per scheme
 * into two opaque stops. The ramp itself is untouched; only the second stop's translucency moves into
 * the colour, so a card sitting on the backdrop keeps one hairline instead of a translucent fill
 * stacking on top of a translucent gradient.
 */
@Composable
private fun authBackdropBrush(): Brush {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme.surface, scheme.surfaceVariant) {
        Brush.verticalGradient(
            colors = listOf(scheme.surface, blendOver(scheme.surface, scheme.surfaceVariant, 0.3f)),
        )
    }
}

/** Opaque `top` painted at [alpha] over an opaque `base`, i.e. the compositing the gradient used to leave to the renderer. */
private fun blendOver(base: Color, top: Color, alpha: Float): Color = Color(
    red = base.red + (top.red - base.red) * alpha,
    green = base.green + (top.green - base.green) * alpha,
    blue = base.blue + (top.blue - base.blue) * alpha,
    alpha = 1f,
)

@Composable
fun AuthScreen(viewModel: AuthViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(authBackdropBrush())
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Logo and branding section
            BahariMrvLogo(
                size = 80.dp,
                primaryColor = MaterialTheme.colorScheme.primary,
                secondaryColor = MaterialTheme.colorScheme.onSurface,
                accentColor = Color(0xFF4A9EDB)
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            
            Text(
                stringResource(R.string.auth_subtitle),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp)
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            // Tagline
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    stringResource(R.string.auth_tagline),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    textAlign = TextAlign.Center
                )
            }
            
            Spacer(modifier = Modifier.height(32.dp))
            
            // Alert messages
            state.error?.let {
                AlertCard(message = it.resolve(), isError = true)
                Spacer(modifier = Modifier.height(12.dp))
            }
            state.message?.let {
                AlertCard(message = it.resolve(), isError = false)
                Spacer(modifier = Modifier.height(12.dp))
            }
            
            // Form content
            if (state.registering) RegisterForm(state, viewModel) else SignInForm(state, viewModel)
            
            Spacer(modifier = Modifier.height(24.dp))
            
            // Security notice
            AuthNotice(
                stringResource(R.string.auth_notice_identity),
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // Powered by BahariLink
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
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
}

@Composable
private fun AlertCard(message: String, isError: Boolean) {
    Card(
        shape = MaterialTheme.shapes.medium,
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Info else Icons.Default.CheckCircle,
                contentDescription = if (isError) stringResource(R.string.auth_cd_error) else stringResource(R.string.auth_cd_notice),
                modifier = Modifier.size(20.dp),
                tint = if (isError)
                    MaterialTheme.colorScheme.onErrorContainer
                else
                    MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                message,
                color = if (isError)
                    MaterialTheme.colorScheme.onErrorContainer
                else
                    MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SignInForm(state: AuthUiState, viewModel: AuthViewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.auth_signin_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.auth_signin_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            
            // Form fields
            EmailField(state, viewModel)
            PasswordField(state, viewModel)
            
            // Sign in button
            Button(
                onClick = viewModel::signIn,
                enabled = !state.loading && state.email.isNotBlank() && state.password.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(stringResource(R.string.auth_sign_in), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            
            // Divider with text
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.auth_or),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.weight(1f))
            }
            
            // Jahazi SSO
            JahaziRow(state, viewModel)
            
            // Register link
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.auth_no_account),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { viewModel.update { it.copy(registering = true, error = null, message = null) } }
                ) {
                    Text(stringResource(R.string.auth_create_account), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun RegisterForm(state: AuthUiState, viewModel: AuthViewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.auth_register_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.auth_register_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            
            // Identity provisioning notice
            AuthNotice(
                stringResource(R.string.auth_notice_provisioning),
            )
            
            // Form fields
            OutlinedTextField(
                value = state.displayName,
                onValueChange = { value -> viewModel.update { it.copy(displayName = value) } },
                label = { Text(stringResource(R.string.auth_field_full_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium
            )
            
            EmailField(state, viewModel)
            PhoneField(state, viewModel)
            OutlinedTextField(
                value = state.county,
                onValueChange = { value -> viewModel.update { it.copy(county = value) } },
                label = { Text(stringResource(R.string.auth_field_county)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            )
            OutlinedTextField(
                value = state.region,
                onValueChange = { value -> viewModel.update { it.copy(region = value) } },
                label = { Text(stringResource(R.string.auth_field_region)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            )
            PasswordField(state, viewModel)
            
            // Role selection
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GroupHeading(stringResource(R.string.auth_role_heading))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    registrationRoles.forEach { (code, labelRes) ->
                        SelectChip(
                            label = stringResource(labelRes),
                            selected = state.role == code,
                            onClick = { viewModel.update { it.copy(role = code) } },
                        )
                    }
                }
                // Names the code that goes on the wire, so the label above cannot be mistaken for it.
                val sentRole = state.role
                // buildAnnotatedString takes a plain lambda, so the copy is resolved in the composition
                // above it. The spaces the shipped literals carried are re-added here, so the rendered
                // sentence is unchanged.
                val sendsLabel = stringResource(
                    if (sentRole.isBlank()) R.string.auth_role_hint_prefix_required else R.string.auth_role_hint_prefix,
                )
                val codeNote = stringResource(R.string.auth_role_hint_suffix)
                Text(
                    buildAnnotatedString {
                        append("$sendsLabel ")
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)) {
                            append(sentRole)
                        }
                        append(" $codeNote")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            
            // Register button
            Button(
                onClick = viewModel::register,
                enabled = !state.loading && state.email.isNotBlank() && state.password.length >= 12 &&
                    state.displayName.isNotBlank() && state.role.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(stringResource(R.string.auth_create_account), fontWeight = FontWeight.SemiBold)
                }
            }
            
            // Back to sign in
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.auth_have_account),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { viewModel.update { it.copy(registering = false, error = null, message = null) } }
                ) {
                    Text(stringResource(R.string.auth_sign_in), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun EmailField(state: AuthUiState, viewModel: AuthViewModel) {
    OutlinedTextField(
        value = state.email,
        onValueChange = { value -> viewModel.update { it.copy(email = value) } },
        label = { Text(stringResource(R.string.auth_field_email)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    )
}

@Composable
private fun PasswordField(state: AuthUiState, viewModel: AuthViewModel) {
    var passwordVisible by remember { mutableStateOf(false) }

    // Filed finding, reproduced on purpose: this supporting text is rendered by both forms but only
    // register gates on `password.length >= 12`; sign in gates on `isNotBlank()`. Profile's
    // confirmation-password dialog enforces 12–128 with inline errors. The rules stay divergent here.
    OutlinedTextField(
        value = state.password,
        onValueChange = { value -> viewModel.update { it.copy(password = value) } },
        label = { Text(stringResource(R.string.market_field_password)) },
        supportingText = { Text(stringResource(R.string.auth_password_hint)) },
        singleLine = true,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                Icon(
                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (passwordVisible) stringResource(R.string.auth_cd_hide_password) else stringResource(R.string.auth_cd_show_password),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    )
}

@Composable
private fun PhoneField(state: AuthUiState, viewModel: AuthViewModel) {
    OutlinedTextField(
        value = state.phone,
        onValueChange = { value -> viewModel.update { it.copy(phone = value) } },
        label = { Text(stringResource(R.string.auth_field_phone)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    )
}

@Composable
private fun JahaziRow(state: AuthUiState, viewModel: AuthViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = viewModel::startJahaziSignIn,
            enabled = viewModel.configured && !state.loading,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        ) {
            if (state.loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                if (state.loading) stringResource(R.string.auth_jahazi_connecting) else stringResource(R.string.auth_jahazi_continue),
                fontWeight = FontWeight.Medium
            )
        }
        
        if (!viewModel.configured) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    stringResource(R.string.auth_jahazi_unconfigured),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }
    }
}

/**
 * The tour's `HintNote` shape, reused here so both screens say "read this before you act" the same
 * way: a flat surface with a tertiary rail rather than a second translucent fill on the gradient.
 * Every sentence it carries is the one the screen already printed.
 */
@Composable
private fun AuthNotice(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.tertiary),
        )
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
