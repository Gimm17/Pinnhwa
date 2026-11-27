package io.github.landwarderer.futon.settings.ai

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.ai.data.AiClientService
import io.github.landwarderer.futon.ai.domain.AiConnectionTestResult
import io.github.landwarderer.futon.ai.domain.AiProvider
import io.github.landwarderer.futon.ai.domain.AiUsageSnapshot
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.prefs.observeAsStateFlow
import io.github.landwarderer.futon.core.ui.BaseViewModel
import io.github.landwarderer.futon.core.util.ext.MutableEventFlow
import io.github.landwarderer.futon.core.util.ext.call
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import javax.inject.Inject

@HiltViewModel
class AiSettingsViewModel @Inject constructor(
	private val settings: AppSettings,
	private val aiClientService: AiClientService,
) : BaseViewModel() {

	val isTestingConnection = MutableStateFlow(false)
	val usageSnapshot = MutableStateFlow(aiClientService.getUsageSnapshot())
	val onConnectionTestResult = MutableEventFlow<Result<AiConnectionTestResult>>()

	val provider = settings.observeAsStateFlow(
		scope = viewModelScope + Dispatchers.IO,
		key = AppSettings.KEY_AI_PROVIDER,
		valueProducer = { AiProvider.fromId(aiProviderId) },
	)

	fun refreshUsage() {
		usageSnapshot.value = aiClientService.getUsageSnapshot()
	}

	fun resetDailyUsage() {
		aiClientService.resetDailyUsage()
		refreshUsage()
	}

	fun onProviderChanged(newProviderId: String?, oldProviderId: String?) {
		val oldProvider = AiProvider.fromId(oldProviderId)
		val nextProvider = AiProvider.fromId(newProviderId)
		val currentModel = settings.aiModel
		if (currentModel.isNullOrBlank() || currentModel == oldProvider.defaultModel) {
			settings.aiModel = nextProvider.defaultModel
		}
		val currentBaseUrl = settings.aiBaseUrl
		if (currentBaseUrl.isNullOrBlank() || currentBaseUrl == oldProvider.defaultBaseUrl) {
			settings.aiBaseUrl = nextProvider.defaultBaseUrl
		}
	}

	fun testConnection() {
		if (isTestingConnection.value) return
		launchJob(Dispatchers.IO) {
			isTestingConnection.value = true
			try {
				val result = runCatching { aiClientService.testConnection() }
				onConnectionTestResult.call(result)
			} finally {
				isTestingConnection.value = false
			}
		}
	}

	fun currentUsage(): AiUsageSnapshot = aiClientService.getUsageSnapshot()
}
