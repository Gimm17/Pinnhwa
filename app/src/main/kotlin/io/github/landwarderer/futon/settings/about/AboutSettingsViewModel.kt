package io.github.landwarderer.futon.settings.about

import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.core.github.AppUpdateRepository
import io.github.landwarderer.futon.core.github.AppVersion
import io.github.landwarderer.futon.core.ui.BaseViewModel
import io.github.landwarderer.futon.core.util.ext.MutableEventFlow
import io.github.landwarderer.futon.core.util.ext.call
import io.github.landwarderer.futon.core.util.ext.printStackTraceDebug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class AboutSettingsViewModel @Inject constructor(
	private val appUpdateRepository: AppUpdateRepository,
) : BaseViewModel() {

	private val _isCheckingUpdate = MutableStateFlow(false)
	val isCheckingUpdate = _isCheckingUpdate.asStateFlow()

	val onUpdateAvailable = MutableEventFlow<AppVersion>()
	val onUpToDate = MutableEventFlow<Unit>()
	val onCheckFailed = MutableEventFlow<Unit>()

	fun checkForUpdates() {
		if (_isCheckingUpdate.value) return
		launchJob(Dispatchers.IO) {
			_isCheckingUpdate.value = true
			try {
				runCatchingCancellable {
					appUpdateRepository.fetchUpdateOrThrow()
				}.onSuccess { version ->
					if (version != null) {
						onUpdateAvailable.call(version)
					} else {
						onUpToDate.call(Unit)
					}
				}.onFailure {
					it.printStackTraceDebug("AboutSettingsViewModel::checkForUpdates")
					onCheckFailed.call(Unit)
				}
			} finally {
				_isCheckingUpdate.value = false
			}
		}
	}
}
