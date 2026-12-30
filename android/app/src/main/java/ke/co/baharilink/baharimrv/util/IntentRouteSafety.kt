package ke.co.baharilink.baharimrv.util

import android.content.Intent
import android.net.Uri

object IntentRouteSafety {
    fun authCallbackUri(source: Intent?, redirectUri: String): Uri? {
        if (source?.action != Intent.ACTION_VIEW) return null
        val uri = source.data ?: return null
        return uri.takeIf { isExpectedCallback(it, redirectUri) }
    }

    fun isExpectedCallback(uri: Uri, redirectUri: String): Boolean {
        val redirect = runCatching { Uri.parse(redirectUri) }.getOrNull() ?: return false
        val redirectScheme = redirect.scheme?.takeIf { it.isNotBlank() } ?: return false
        if (!redirectScheme.equals(uri.scheme, ignoreCase = true)) return false

        val expectedHost = redirect.host
        val actualHost = uri.host
        val hostMatches = if (expectedHost.isNullOrBlank()) {
            actualHost.isNullOrBlank()
        } else {
            expectedHost.equals(actualHost, ignoreCase = true)
        }
        if (!hostMatches) return false

        val redirectPath = redirect.path.orEmpty().trimEnd('/')
        val actualPath = uri.path.orEmpty().trimEnd('/')
        return redirectPath.isBlank() || actualPath == redirectPath
    }

    fun satelliteRouteFromIntent(action: String?, extraRoute: String?): String? {
        if (action != ACTION_OPEN_ROUTE) return null
        val route = extraRoute?.trim().orEmpty()
        if (!route.startsWith("satellite/")) return null
        val projectId = route.removePrefix("satellite/")
        return route.takeIf { projectId.isNotBlank() && '/' !in projectId && '?' !in projectId && '&' !in projectId }
    }

    const val ACTION_OPEN_ROUTE = "ke.co.baharilink.baharimrv.OPEN_ROUTE"
}
