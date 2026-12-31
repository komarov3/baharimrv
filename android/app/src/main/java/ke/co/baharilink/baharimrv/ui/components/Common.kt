package ke.co.baharilink.baharimrv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.AmountDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.theme.extendedColors
import ke.co.baharilink.baharimrv.ui.uiLiteral
import retrofit2.HttpException

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Success<T>(val data: T) : LoadState<T>
    /**
     * A failed load. `text` is the copy the surface renders: a resource when this app wrote the
     * message, a literal when it arrived from the server, so switching language re-renders the
     * failures the app owns instead of the English sentence captured at the moment of the throw.
     */
    data class Error(val text: UiText) : LoadState<Nothing> {
        constructor(message: String) : this(uiLiteral(message))
    }
}

@Composable
fun StatusChip(text: String, modifier: Modifier = Modifier, tone: ChipTone = ChipTone.NEUTRAL) {
    val colors = MaterialTheme.colorScheme
    val (container, border, content) = when (tone) {
        ChipTone.POSITIVE -> Triple(colors.primaryContainer, colors.primary, colors.onPrimaryContainer)
        ChipTone.WARNING -> Triple(colors.tertiaryContainer, colors.tertiary, colors.onTertiaryContainer)
        ChipTone.ERROR -> Triple(colors.errorContainer, colors.error, colors.onErrorContainer)
        ChipTone.NEUTRAL -> Triple(colors.surface, colors.outline, colors.onSurfaceVariant)
    }
    Surface(
        modifier = modifier,
        color = container,
        contentColor = content,
        shape = CircleShape,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

enum class ChipTone { POSITIVE, WARNING, ERROR, NEUTRAL }

@Composable
fun stateTone(status: String): ChipTone = when (status.uppercase()) {
    "VERIFIED", "ANCHORED", "CONFIRMED", "RECONCILED", "ACTIVE", "ISSUED", "RETIRED", "STORED", "APPROVE", "PAID" -> ChipTone.POSITIVE
    "FAILED", "REJECTED", "REVOKED", "DISPUTED", "VERIFICATION_FAILED", "SYNC_CONFLICT", "REJECT", "SUPERSEDED", "SUSPENDED" -> ChipTone.ERROR
    "PENDING", "PENDING_PAYMENT", "PROCESSING", "UNVERIFIED", "ACHIEVED_UNVERIFIED", "SANDBOX", "PROOF_PENDING", "ON_DEVICE", "UPLOADING", "ANCHORING",
    "AWAITING_VERIFICATION", "SUBMITTED", "SYNC_FAILED", "REQUESTED", "IN_REVIEW", "CORRECTIONS_REQUESTED",
    "REQUEST_CORRECTIONS", "PROVISIONING", "FAILED_PROVISIONING", "PENDING_RECOVERY" -> ChipTone.WARNING
    else -> ChipTone.NEUTRAL
}

/**
 * Names the ledger a reference came from. A sandbox value is labelled sandbox; the
 * client never renders an integration mode it did not receive from the server.
 */
@StringRes
internal fun chainNetworkLabelRes(network: String?): Int = when (network?.lowercase()) {
    "iota_testnet", "testnet" -> R.string.chain_label_iota_testnet
    "iota_mainnet", "mainnet" -> R.string.chain_label_iota_mainnet
    "iota" -> R.string.chain_label_iota
    null, "" -> R.string.chain_label_unavailable
    else -> R.string.chain_label_sandbox
}

@Composable
fun chainNetworkLabel(network: String?): String = stringResource(chainNetworkLabelRes(network))

/** Renders an RFC3339 instant in the device's zone, or the raw value if it will not parse. */
fun formatInstant(value: String?, unavailable: String): String {
    if (value.isNullOrBlank()) return unavailable
    val parsed = runCatching {
        OffsetDateTime.parse(value).toInstant().atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy • HH:mm"))
    }.getOrNull()
    return parsed ?: value
}

/**
 * The timestamp for copy built outside a composition: the missing word is a resource so a language switch
 * can still render it, the formatted value is data.
 */
fun formatInstantText(value: String?): UiText {
    if (value.isNullOrBlank()) return UiText(R.string.satellite_timestamp_missing)
    val parsed = runCatching {
        OffsetDateTime.parse(value).toInstant().atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy • HH:mm"))
    }.getOrNull()
    return uiLiteral(parsed ?: value)
}

/** Only the missing-timestamp word is copy; an unparseable value still prints as sent. */
@Composable
fun formatInstant(value: String?): String =
    formatInstant(value, stringResource(R.string.satellite_timestamp_missing))

/** Decimal strings stay decimal: no float ever touches an amount or a quantity. */
fun formatAmount(amount: AmountDto?, unavailable: String): String {
    if (amount == null) return unavailable
    val value = runCatching { BigDecimal(amount.amount).stripTrailingZeros().toPlainString() }.getOrDefault(amount.amount)
    return "$value ${amount.currency}"
}

@Composable
fun formatAmount(amount: AmountDto?): String =
    formatAmount(amount, stringResource(R.string.home_value_unavailable))

@Composable
fun SectionHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        action?.invoke()
    }
}

@Composable
fun LedgerCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** Wireframe micro label (`ttl-xs`): the small bold caption that names a section. */
@Composable
fun MicroLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = 6.dp),
    )
}

@Composable
fun ContextHeader(
    title: String,
    subtitle: String,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
fun ExpandableSection(
    title: String,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val chevronRotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "expandChevron",
    )
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(title, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.common_collapse_section else R.string.common_expand_section,
                    title,
                ),
                modifier = Modifier.rotate(chevronRotation),
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = expanded,
            enter = androidx.compose.animation.expandVertically(animationSpec = androidx.compose.animation.core.tween(200)) + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically(animationSpec = androidx.compose.animation.core.tween(150)) + androidx.compose.animation.fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

fun Modifier.dashedBorder(color: Color, radius: Dp, width: Dp = 1.dp): Modifier = drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(
            width = width.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
        ),
    )
}

@Composable
fun LoadingState(label: String? = null) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(40.dp))
        Text(label ?: stringResource(R.string.common_loading_data), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun EmptyState(title: String, detail: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    LedgerCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                OutlinedButton(onClick = onAction, modifier = Modifier.height(48.dp)) { Text(actionLabel) }
            }
        }
    }
}

@Composable
fun EmptyState(title: UiText, detail: UiText, actionLabel: UiText? = null, onAction: (() -> Unit)? = null) =
    EmptyState(title.resolve(), detail.resolve(), actionLabel?.resolve(), onAction)

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)? = null) {
    LedgerCard {
        Text(
            stringResource(R.string.common_error_load_failed),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
        )
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onRetry != null) {
            Button(onClick = onRetry, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.common_retry))
            }
        }
    }
}

@Composable
fun ErrorState(text: UiText, onRetry: (() -> Unit)? = null) = ErrorState(text.resolve(), onRetry)

@Composable
fun OfflineBanner() {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Text(
            stringResource(R.string.common_offline_banner),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/**
 * Shimmering placeholder block for loading content. Pulse stays subtle and loops
 * at 900ms so a slow network reads as "working", not "stuck".
 */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.small) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "shimmerAlpha",
    )
    Box(
        modifier = modifier
            .background(MaterialTheme.extendedColors.skeleton.copy(alpha = alpha), shape)
    )
}

/** Card-shaped skeleton matching LedgerCard geometry while real content loads. */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 3) {
    LedgerCard(modifier = modifier) {
        ShimmerBox(Modifier.fillMaxWidth(0.4f).height(14.dp))
        repeat(lines) {
            ShimmerBox(Modifier.fillMaxWidth(if (it == lines - 1) 0.7f else 1f).height(12.dp))
        }
    }
}

@Composable
fun KeyValue(label: String, value: String, valueColor: Color = Color.Unspecified, monospace: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = 0.75f))
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * How a failure is explained to the user. The rule: a message the sender included travels verbatim,
 * only the fallback this app invents names a resource, so a language switch re-renders it.
 */
fun Throwable.readableMessageText(): UiText = when (this) {
    is IOException -> UiText(R.string.common_err_no_connection)
    is HttpException -> UiText(R.string.common_err_http, listOf(code()))
    is IllegalArgumentException, is IllegalStateException ->
        orCopy(UiText(R.string.common_err_request_rejected))

    else -> orCopy(UiText(R.string.common_err_unexpected))
}

/**
 * A guard whose sentence belongs to the app rather than the API: the message is a resource id, so the
 * surface renders it in the language the user picked. Extends [IllegalArgumentException] so every
 * existing `catch (error: Exception)` and validation path keeps working unchanged.
 */
class CopyFailure(val text: UiText) : IllegalArgumentException()

/** The caller's own text when it carried one, otherwise the app's copy for this failure. */
fun Throwable.orCopy(fallback: UiText): UiText = when (this) {
    is CopyFailure -> text
    else -> message?.takeIf { it.isNotBlank() }?.let { uiLiteral(it) } ?: fallback
}

/**
 * Wireframe C4: Verified badge - green circle with white checkmark
 */
@Composable
fun VerifiedBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.size(24.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = stringResource(R.string.common_verified),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

/**
 * Wireframe C3: Stage number circle for verification pipeline
 * Shows numbered circle, with optional checkmark overlay for completed stages
 */
@Composable
fun StageNumberCircle(
    number: String,
    isCompleted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (isCompleted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (isCompleted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                if (isCompleted) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.common_completed),
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Text(text = number, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Wireframe C1: Wallet revenue stream row
 * Shows label and emerald-colored amount, right-aligned
 */
@Composable
fun WalletRevenueStream(
    label: String,
    amount: String,
    modifier: Modifier = Modifier,
    amountColor: Color = Color.Unspecified,
    amountWeight: FontWeight = FontWeight.Bold,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = amount,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = amountWeight,
            color = amountColor,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * Wireframe C4: Format price with emoji for marketplace listings
 */
fun formatPrice(amount: AmountDto?, unavailable: String): String {
    if (amount == null) return unavailable
    val value = runCatching {
        BigDecimal(amount.amount).stripTrailingZeros().toPlainString()
    }.getOrDefault(amount.amount)
    return if (amount.currency.uppercase() == "USD") "$$value" else "$value ${amount.currency}"
}

@Composable
fun formatPrice(amount: AmountDto?): String =
    formatPrice(amount, stringResource(R.string.market_price_unavailable))

/**
 * Wireframe C4: Navy background card for retirement certificates
 */
@Composable
fun NavyLedgerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFF12263B), // navy
            contentColor = Color(0xFFDFF2FB)  // light blue
        ),
        border = BorderStroke(1.dp, Color(0xFF2A4356)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

// ── Ledger sheet primitives (design/planting-activity-redesign.html) ──────────

/** Tabular figures so measurements align down a column instead of jittering per glyph. */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

/**
 * One bordered, flat container for a run of hairline-separated rows.
 * Replaces stacks of identical cards, which DESIGN.md forbids nesting.
 */
@Composable
fun GroupSheet(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        content = content,
    )
}

/** 1 dp rule along the top edge, inset so it starts where the row's text starts. */
fun Modifier.hairlineTop(color: Color, inset: Dp = 0.dp): Modifier = drawBehind {
    val stroke = 1.dp.toPx()
    drawLine(color, Offset(inset.toPx(), stroke / 2f), Offset(size.width, stroke / 2f), stroke)
}

/** Row geometry inside a [GroupSheet]: 14 dp horizontal, 11 dp vertical, inset hairline. */
@Composable
fun Modifier.sheetRow(divider: Boolean = true): Modifier {
    val withRule = if (divider) hairlineTop(MaterialTheme.colorScheme.outlineVariant, inset = 14.dp) else this
    return withRule.padding(horizontal = 14.dp, vertical = 11.dp)
}

/** Section label above a group: small, bold, tracked, uppercase. Never a heading's decoration. */
@Composable
fun GroupHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(Locale.ROOT),
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.9.sp),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A label/value line inside a [GroupSheet]. [muted] is how an absent value is shown. */
@Composable
fun SheetDefRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    divider: Boolean = true,
    monospace: Boolean = false,
    muted: Boolean = false,
    valueColor: Color = Color.Unspecified,
) {
    val body = MaterialTheme.typography.bodyMedium
    Row(
        modifier = modifier.fillMaxWidth().sheetRow(divider),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = body, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(
            text = value,
            style = body.merge(TabularFigures).copy(
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            ),
            fontWeight = if (muted) FontWeight.Normal else FontWeight.SemiBold,
            color = when {
                muted -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> valueColor
            },
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.25f),
        )
    }
}

/**
 * One status encoding: a dot and a word. Colour follows the existing [ChipTone] mapping, so a
 * pending state never borrows the colour of a verified one.
 */
@Composable
fun StatusDot(text: String, tone: ChipTone, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dot = when (tone) {
        ChipTone.POSITIVE -> colors.primary
        ChipTone.WARNING -> colors.tertiary
        ChipTone.ERROR -> colors.error
        ChipTone.NEUTRAL -> colors.outline
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).background(dot, CircleShape))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (tone == ChipTone.NEUTRAL) colors.onSurfaceVariant else dot,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A figure in the outcome ledger: value with an explicit source line, never a bare number. */
@Composable
fun FigureCell(label: String, value: String, source: String, modifier: Modifier = Modifier, absent: Boolean = false) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = (if (absent) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall)
                .merge(TabularFigures),
            fontWeight = if (absent) FontWeight.SemiBold else FontWeight.Bold,
            color = if (absent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Bordered expand/collapse row for content that is real but not scannable-first: identifiers,
 * provenance, optional detail. Keeps everything one tap away instead of on the surface.
 */
@Composable
fun Disclosure(
    title: String,
    subtitle: String? = null,
    trailingValue: String? = null,
    initiallyExpanded: Boolean = false,
    bordered: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val rotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = androidx.compose.animation.core.tween(180),
        label = "disclosureChevron",
    )
    val shape = MaterialTheme.shapes.small
    val container = if (bordered) {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
    } else {
        modifier.fillMaxWidth()
    }
    Column(container) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (trailingValue != null) {
                Text(
                    trailingValue,
                    style = MaterialTheme.typography.labelMedium.merge(TabularFigures),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.common_collapse_section else R.string.common_expand_section,
                    title,
                ),
                modifier = Modifier.size(20.dp).rotate(rotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = androidx.compose.animation.core.tween(200)) + fadeIn(),
            exit = shrinkVertically(animationSpec = androidx.compose.animation.core.tween(150)) + fadeOut(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

// ── Shared chrome for the full-sweep redesign (design/field-operations.html,
//    design/monitoring.html, design/account.html, design/value-and-trust.html) ──

/**
 * Two-line app bar. Every redesigned surface that previously opened on a bare
 * [Column] with a title as its first scrolled item now carries the same title
 * and subtitle here, so the destination stops scrolling away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BahariAppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        modifier = modifier,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

/**
 * The OpenStreetMap credit. A licence obligation rather than decoration: one
 * call site so every tile surface renders the same localised string, and it is
 * deliberately not routed through the status tone rule.
 */
@Composable
fun MapAttribution(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.satellite_osm_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = MapOverlayInk,
        modifier = modifier,
    )
}

/** Fixed ink for text stamped over MAPNIK tiles, which never change tone with the app. */
private val MapOverlayInk = Color(0xFF1F2B3A)

/** Small fixed-tone label over tiles: coordinates, accuracy, derived area, acquisition date. */
@Composable
fun MapOverlayLabel(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = Color(0xCC000000),
        contentColor = Color.White,
        shape = MaterialTheme.shapes.extraSmall,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Elevated, hairline-topped action block that stays above the scroll on editor screens. */
@Composable
fun StickyFooter(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/** Selectable filter chip on the app's own control radius. Replaces filled/outlined button pairs. */
@Composable
fun SelectChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraSmall
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = colors.primary,
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
        )
    }
}

/**
 * Thousands grouping for display only. The server string stays the value that
 * is compared and stored; anything that is not a plain number is returned
 * untouched so a unit suffix or a sentinel never gets mangled.
 */
internal fun groupThousands(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.contains(',')) return raw
    val sign = trimmed.first().takeIf { it == '-' || it == '+' }?.toString().orEmpty()
    val digits = trimmed.drop(sign.length)
    val intPart = digits.substringBefore('.')
    if (intPart.isEmpty() || !intPart.all { it.isDigit() }) return raw
    val grouped = intPart.reversed().chunked(3).joinToString(",").reversed()
    val fraction = if (digits.contains('.')) "." + digits.substringAfter('.') else ""
    return sign + grouped + fraction
}
