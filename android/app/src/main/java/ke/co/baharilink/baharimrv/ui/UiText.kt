package ke.co.baharilink.baharimrv.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/**
 * Copy named by a producer that is not in a composition: a ViewModel building an error, or a pure
 * mapper turning server counts into a line. The surface that renders it resolves it, so switching
 * language re-renders every message instead of leaving English baked into state.
 *
 * `literal` carries text the app does not own — a message the server returned, or an unrecognised
 * role code printed as it arrived. It travels the same field so one render site handles both, and it
 * stays verbatim in every language rather than being claimed as translatable copy.
 */
data class UiText(
    @StringRes val id: Int,
    val args: List<Any> = emptyList(),
    val literal: String? = null,
)

/**
 * The text this copy stands for, in the language the user picked. An argument may itself be `UiText` —
 * a sentence inside a sentence — so nesting works without the producer holding a Context.
 */
@Composable
fun UiText.resolve(): String {
    literal?.let { return it }
    if (args.none { it is UiText }) return stringResource(id, *args.toTypedArray())
    val parts = arrayOfNulls<Any>(args.size)
    for (index in args.indices) {
        val arg = args[index]
        parts[index] = if (arg is UiText) arg.resolve() else arg
    }
    return stringResource(id, *parts.requireNoNulls())
}

/**
 * [resolve] for copy built outside a composition: a notification line, a chooser title, or text stored
 * with the record rather than shown from it. It reads the language picked now, not the one displaying it
 * later.
 */
fun UiText.render(resources: Resources): String {
    literal?.let { return it }
    val parts = Array(args.size) { index ->
        val arg = args[index]
        if (arg is UiText) arg.render(resources) else arg
    }
    return resources.getString(id, *parts)
}

/** Text that arrived from outside the app and is shown as it came. */
fun uiLiteral(text: String): UiText = UiText(0, literal = text)
