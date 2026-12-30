package ke.co.baharilink.baharimrv.util

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IntentRouteSafetyTest {
    private val redirect = "baharimrv://callback/auth"

    @Test
    fun acceptsOnlyConfiguredSchemeHostAndPath() {
        assertTrue(IntentRouteSafety.isExpectedCallback(Uri.parse("baharimrv://callback/auth?code=abc"), redirect))
        assertFalse(IntentRouteSafety.isExpectedCallback(Uri.parse("https://evil.example/auth?code=abc"), redirect))
        assertFalse(IntentRouteSafety.isExpectedCallback(Uri.parse("baharimrv://other.example/auth?code=abc"), redirect))
        assertFalse(IntentRouteSafety.isExpectedCallback(Uri.parse("baharimrv://callback/other?code=abc"), redirect))
    }

    @Test
    fun ignoresActionViewIntentsForOtherUrls() {
        val externalLink = Intent(Intent.ACTION_VIEW, Uri.parse("https://mangrove.example/proofs/123"))
        assertNull(IntentRouteSafety.authCallbackUri(externalLink, "https://api.example/oauth/callback"))
        val good = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.example/oauth/callback?state=x&code=y"))
        assertEquals(Uri.parse("https://api.example/oauth/callback?state=x&code=y"), IntentRouteSafety.authCallbackUri(good, "https://api.example/oauth/callback"))
    }

    @Test
    fun satelliteRouteRejectsForeignActionsAndMalformedRoutes() {
        val action = IntentRouteSafety.ACTION_OPEN_ROUTE
        assertEquals("satellite/proj-1", IntentRouteSafety.satelliteRouteFromIntent(action, "satellite/proj-1"))
        assertNull(IntentRouteSafety.satelliteRouteFromIntent(Intent.ACTION_VIEW, "satellite/proj-1"))
        assertNull(IntentRouteSafety.satelliteRouteFromIntent(action, "credits"))
        assertNull(IntentRouteSafety.satelliteRouteFromIntent(action, "satellite/"))
        assertNull(IntentRouteSafety.satelliteRouteFromIntent(action, "satellite/a/b"))
    }
}
