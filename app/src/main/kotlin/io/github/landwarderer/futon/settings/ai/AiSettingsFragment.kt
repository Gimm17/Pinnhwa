package io.github.landwarderer.futon.settings.ai

import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.fragment.app.viewModels
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.ai.domain.AiConnectionTestResult
import io.github.landwarderer.futon.ai.domain.AiProvider
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.ui.BasePreferenceFragment
import io.github.landwarderer.futon.core.ui.dialog.buildAlertDialog
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.core.util.ext.observeEvent
import org.koitharu.kotatsu.parsers.util.nullIfEmpty

@AndroidEntryPoint
class AiSettingsFragment :
	BasePreferenceFragment(R.string.pinnhwa_ai),
	SharedPreferences.OnSharedPreferenceChangeListener {

	private val viewModel by viewModels<AiSettingsViewModel>()
	private var lastProviderId: String = "gemini"

	override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
		addPreferencesFromResource(R.xml.pref_ai)
		lastProviderId = settings.aiProviderId

		findPreference<ListPreference>(AppSettings.KEY_AI_PROVIDER)?.let { pref ->
			pref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
			pref.setOnPreferenceChangeListener { _, newValue ->
				val newId = newValue as? String
				viewModel.onProviderChanged(newId, lastProviderId)
				lastProviderId = newId ?: lastProviderId
				syncDynamicInputs()
				true
			}
		}

		findPreference<ListPreference>(AppSettings.KEY_AI_TARGET_LANGUAGE)?.let { pref ->
			pref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
			pref.setOnPreferenceChangeListener { _, newValue ->
				val selected = newValue as? String
				updateCustomLanguageVisibility(selected)
				true
			}
		}

		findPreference<EditTextPreference>(AppSettings.KEY_AI_CUSTOM_LANGUAGE)?.let { pref ->
			pref.setOnBindEditTextListener { editText ->
				editText.setHint(R.string.ai_custom_language_hint)
				editText.inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
			}
			pref.summaryProvider = Preference.SummaryProvider<EditTextPreference> { editPref ->
				editPref.text?.trim()?.nullIfEmpty() ?: getString(R.string.ai_custom_language_not_set)
			}
		}
		updateCustomLanguageVisibility(settings.aiTargetLanguageSelection)

		findPreference<EditTextPreference>(AppSettings.KEY_AI_API_KEY)?.let { pref ->
			pref.setOnBindEditTextListener { editText ->
				editText.setHint(R.string.ai_api_key_hint)
				editText.inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
			}
			pref.summaryProvider = Preference.SummaryProvider<EditTextPreference> { editPref ->
				maskApiKey(editPref.text)
			}
		}

		findPreference<EditTextPreference>(AppSettings.KEY_AI_MODEL)?.let { pref ->
			pref.setOnBindEditTextListener { editText ->
				val provider = AiProvider.fromId(settings.aiProviderId)
				editText.hint = provider.defaultModel
				editText.inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
			}
			pref.summaryProvider = Preference.SummaryProvider<EditTextPreference> { editPref ->
				val provider = AiProvider.fromId(settings.aiProviderId)
				editPref.text?.trim()?.nullIfEmpty() ?: provider.defaultModel
			}
		}

		findPreference<EditTextPreference>(AppSettings.KEY_AI_BASE_URL)?.let { pref ->
			pref.setOnBindEditTextListener { editText ->
				val provider = AiProvider.fromId(settings.aiProviderId)
				editText.hint = provider.defaultBaseUrl
				editText.inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
			}
			pref.summaryProvider = Preference.SummaryProvider<EditTextPreference> { editPref ->
				val provider = AiProvider.fromId(settings.aiProviderId)
				editPref.text?.trim()?.nullIfEmpty() ?: provider.defaultBaseUrl
			}
		}

		findPreference<EditTextPreference>(AppSettings.KEY_AI_DAILY_LIMIT)?.let { pref ->
			pref.setOnBindEditTextListener { editText ->
				editText.inputType = EditorInfo.TYPE_CLASS_NUMBER
				editText.hint = "50"
			}
			pref.summaryProvider = Preference.SummaryProvider<EditTextPreference> { editPref ->
				val limit = editPref.text?.trim()?.toIntOrNull() ?: 50
				if (limit <= 0) {
					getString(R.string.ai_daily_limit_unlimited)
				} else {
					getString(R.string.ai_daily_limit_summary, limit)
				}
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		settings.subscribe(this)
		viewModel.refreshUsage()
		viewModel.isTestingConnection.observe(viewLifecycleOwner) { testing ->
			findPreference<Preference>(AppSettings.KEY_AI_TEST)?.let { pref ->
				pref.isEnabled = !testing
				pref.setSummary(if (testing) R.string.ai_testing_connection else R.string.ai_test_connection_summary)
			}
		}
		viewModel.usageSnapshot.observe(viewLifecycleOwner) { snapshot ->
			findPreference<Preference>(AppSettings.KEY_AI_RESET_USAGE)?.summary = if (snapshot.dailyLimit > 0) {
				getString(R.string.ai_usage_today_limited, snapshot.usedToday, snapshot.dailyLimit)
			} else {
				getString(R.string.ai_usage_today_unlimited, snapshot.usedToday)
			}
		}
		viewModel.onConnectionTestResult.observeEvent(viewLifecycleOwner, ::showTestResultDialog)
	}

	override fun onDestroyView() {
		settings.unsubscribe(this)
		super.onDestroyView()
	}

	override fun onPreferenceTreeClick(preference: Preference): Boolean {
		return when (preference.key) {
			AppSettings.KEY_AI_TEST -> {
				viewModel.testConnection()
				true
			}

			AppSettings.KEY_AI_RESET_USAGE -> {
				viewModel.resetDailyUsage()
				true
			}

			else -> super.onPreferenceTreeClick(preference)
		}
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		when (key) {
			AppSettings.KEY_AI_DAILY_LIMIT,
			AppSettings.KEY_AI_USAGE_COUNT,
			AppSettings.KEY_AI_USAGE_DATE -> viewModel.refreshUsage()
		}
	}

	private fun updateCustomLanguageVisibility(selection: String?) {
		findPreference<EditTextPreference>(AppSettings.KEY_AI_CUSTOM_LANGUAGE)?.isVisible =
			selection.equals("custom", ignoreCase = true)
	}

	private fun syncDynamicInputs() {
		findPreference<EditTextPreference>(AppSettings.KEY_AI_MODEL)?.text = settings.aiModel
		findPreference<EditTextPreference>(AppSettings.KEY_AI_BASE_URL)?.text = settings.aiBaseUrl
	}

	private fun showTestResultDialog(result: Result<AiConnectionTestResult>) {
		val ctx = context ?: return
		result.fold(
			onSuccess = { ok ->
				buildAlertDialog(ctx) {
					setTitle(R.string.ai_test_success_title)
					setMessage(
						getString(
							R.string.ai_test_success_message,
							ok.provider.name,
							ok.model,
							ok.latencyMs,
							ok.replyPreview,
						),
					)
					setPositiveButton(android.R.string.ok, null)
				}.show()
			},
			onFailure = { error ->
				buildAlertDialog(ctx) {
					setTitle(R.string.ai_test_failed_title)
					setMessage(error.message ?: error.javaClass.simpleName)
					setPositiveButton(android.R.string.ok, null)
				}.show()
			},
		)
	}

	private fun maskApiKey(raw: String?): String {
		val value = raw?.trim().orEmpty()
		if (value.isEmpty()) {
			return getString(R.string.ai_api_key_not_set)
		}
		return if (value.length <= 6) {
			"••••••"
		} else {
			"••••••••${value.takeLast(4)}"
		}
	}
}
