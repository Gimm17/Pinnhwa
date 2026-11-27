package io.github.landwarderer.futon.stats.ui.achievements

import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.core.ui.BaseViewModel
import io.github.landwarderer.futon.stats.data.StreakAchievementsRepository
import io.github.landwarderer.futon.stats.domain.AchievementsDashboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class AchievementsViewModel @Inject constructor(
	private val repository: StreakAchievementsRepository,
) : BaseViewModel() {

	data class UiState(
		val isLoading: Boolean = true,
		val dashboard: AchievementsDashboard? = null,
		val error: Throwable? = null,
	)

	val uiState = MutableStateFlow(UiState())

	init {
		refresh()
	}

	fun refresh() {
		launchJob(Dispatchers.IO) {
			uiState.value = UiState(isLoading = true)
			runCatchingCancellable {
				repository.loadDashboard()
			}.onSuccess { dashboard ->
				uiState.value = UiState(isLoading = false, dashboard = dashboard)
			}.onFailure { err ->
				uiState.value = UiState(isLoading = false, error = err)
			}
		}
	}
}
