package io.github.landwarderer.futon.explore.ui.vibe

import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.ai.domain.AiVibeDiscoveryUseCase
import io.github.landwarderer.futon.ai.domain.VibeRecommendation
import io.github.landwarderer.futon.core.ui.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class AiVibeDiscoveryViewModel @Inject constructor(
	private val aiVibeDiscoveryUseCase: AiVibeDiscoveryUseCase,
) : BaseViewModel() {

	data class UiState(
		val isLoading: Boolean = false,
		val items: List<VibeRecommendation> = emptyList(),
		val error: Throwable? = null,
	)

	val uiState = MutableStateFlow(UiState())

	fun searchByVibe(prompt: String) {
		val clean = prompt.trim()
		if (clean.isEmpty()) return
		launchJob(Dispatchers.IO) {
			uiState.value = UiState(isLoading = true)
			runCatchingCancellable {
				aiVibeDiscoveryUseCase.discoverByVibe(clean)
			}.onSuccess { recs ->
				uiState.value = UiState(isLoading = false, items = recs)
			}.onFailure { err ->
				uiState.value = UiState(isLoading = false, error = err)
			}
		}
	}

	fun matchMyTaste() {
		launchJob(Dispatchers.IO) {
			uiState.value = UiState(isLoading = true)
			runCatchingCancellable {
				aiVibeDiscoveryUseCase.discoverFromLibrary()
			}.onSuccess { recs ->
				uiState.value = UiState(isLoading = false, items = recs)
			}.onFailure { err ->
				uiState.value = UiState(isLoading = false, error = err)
			}
		}
	}
}
