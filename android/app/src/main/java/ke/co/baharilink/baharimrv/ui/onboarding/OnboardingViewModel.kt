package ke.co.baharilink.baharimrv.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.OnboardingStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class OnboardingViewModel @Inject constructor(private val store: OnboardingStore) : ViewModel() {
    /**
     * Eagerly subscribed so the stored preference is already in memory by the time the session
     * turns authenticated; a lazy read would paint the tour over a returning user's dashboard.
     */
    val status: StateFlow<OnboardingStatus> = store.preferences
        .map { preferences -> OnboardingStatus.Loaded(preferences.completedSubject, preferences.focusRole) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, OnboardingStatus.Loading)

    fun selectRole(role: TourRole) {
        viewModelScope.launch { store.setFocusRole(role.code) }
    }

    fun finish(subject: String, role: TourRole) {
        viewModelScope.launch { store.completeTour(subject, role.code) }
    }
}
