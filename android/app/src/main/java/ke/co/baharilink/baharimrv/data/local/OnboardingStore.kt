package ke.co.baharilink.baharimrv.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.onboardingDataStore by preferencesDataStore(name = "onboarding")

/**
 * What the feature tour remembers about this device.
 *
 * The tour is completed per account subject, not per install: a shared field phone signed in as
 * a monitor and later as a verifier should see the walkthrough again, while the same person
 * signing back in after a token refresh should not.
 */
data class OnboardingPreferences(
    val completedSubject: String?,
    val focusRole: String,
)

@Singleton
class OnboardingStore @Inject constructor(@ApplicationContext private val context: Context) {
    private object Keys {
        val completedSubject = stringPreferencesKey("completed_subject")
        val focusRole = stringPreferencesKey("focus_role")
    }

    val preferences: Flow<OnboardingPreferences> = context.onboardingDataStore.data.map { values ->
        OnboardingPreferences(
            completedSubject = values[Keys.completedSubject],
            focusRole = values[Keys.focusRole].orEmpty(),
        )
    }

    suspend fun completeTour(subject: String, focusRole: String) {
        // An empty subject means the session has not been established yet; recording it would
        // mark the tour done for every anonymous visitor.
        if (subject.isBlank()) return
        context.onboardingDataStore.edit { values ->
            values[Keys.completedSubject] = subject
            values[Keys.focusRole] = focusRole
        }
    }

    suspend fun setFocusRole(focusRole: String) {
        context.onboardingDataStore.edit { values -> values[Keys.focusRole] = focusRole }
    }
}
