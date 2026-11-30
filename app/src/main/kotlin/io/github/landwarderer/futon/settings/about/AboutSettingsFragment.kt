package io.github.landwarderer.futon.settings.about

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.viewModels
import androidx.preference.Preference
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.BuildConfig
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.github.AppUpdateDialog
import io.github.landwarderer.futon.core.nav.router
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.ui.BasePreferenceFragment
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.core.util.ext.observeEvent
import nl.dionsegijn.konfetti.core.models.Shape
import nl.dionsegijn.konfetti.xml.KonfettiView
import nl.dionsegijn.konfetti.xml.image.DrawableImage
import kotlin.random.Random

@AndroidEntryPoint
class AboutSettingsFragment : BasePreferenceFragment(R.string.about) {

	private val viewModel by viewModels<AboutSettingsViewModel>()
	private var versionClickCount = 0
	private lateinit var konfettiView: KonfettiView

	override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
		addPreferencesFromResource(R.xml.pref_about)
		findPreference<Preference>(AppSettings.KEY_APP_VERSION)?.run {
			title = getString(R.string.app_version, BuildConfig.VERSION_NAME)
		}
		findPreference<Preference>(AppSettings.KEY_LINK_TELEGRAM)?.isVisible = false
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?
	): View {
		val list = super.onCreateView(inflater, container, savedInstanceState)
		konfettiView = KonfettiView(requireContext()).apply {
			layoutParams = FrameLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT
			)
			// Ensure it doesn't consume clicks
			isClickable = false
			isFocusable = false
		}
		return FrameLayout(requireContext()).apply {
			layoutParams = ViewGroup.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT
			)
			addView(list)
			addView(konfettiView)
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		viewModel.isCheckingUpdate.observe(viewLifecycleOwner) { checking ->
			findPreference<Preference>(AppSettings.KEY_APP_UPDATE_CHECK)?.run {
				isEnabled = !checking
				setSummary(if (checking) R.string.update_checking else R.string.update_check_summary)
			}
		}
		viewModel.onUpdateAvailable.observeEvent(viewLifecycleOwner) { version ->
			AppUpdateDialog.show(childFragmentManager, version)
		}
		viewModel.onUpToDate.observeEvent(viewLifecycleOwner) {
			Snackbar.make(
				listView,
				getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
				Snackbar.LENGTH_SHORT,
			).show()
		}
		viewModel.onCheckFailed.observeEvent(viewLifecycleOwner) {
			Snackbar.make(listView, R.string.update_check_failed, Snackbar.LENGTH_SHORT).show()
		}
	}

	override fun onDestroyView() {
		(view as? ViewGroup)?.removeView(konfettiView)
		super.onDestroyView()
	}

	override fun onPreferenceTreeClick(preference: Preference): Boolean {
		return when (preference.key) {
			AppSettings.KEY_APP_UPDATE_CHECK -> {
				viewModel.checkForUpdates()
				true
			}

			AppSettings.KEY_APP_VERSION -> {
				versionClickCount++
				if (versionClickCount == 8) {
					versionClickCount = 0
					triggerEasterEgg()
				}
				true
			}

			AppSettings.KEY_ABOUT_ONBOARDING -> {
				router.openOnboarding()
				true
			}

			AppSettings.KEY_LINK_WEBLATE -> {
				openLink(R.string.url_weblate, preference.title)
				true
			}

			AppSettings.KEY_LINK_GITHUB -> {
				openLink(R.string.url_github, preference.title)
				true
			}

			AppSettings.KEY_LINK_MANUAL -> {
				openLink(R.string.url_user_manual, preference.title)
				true
			}

			AppSettings.KEY_LINK_TELEGRAM -> {
				if (!openLink(R.string.url_telegram, null)) {
					openLink(R.string.url_telegram_web, preference.title)
				}
				true
			}

			else -> super.onPreferenceTreeClick(preference)
		}
	}

	private fun triggerEasterEgg() {
		val drawable = ContextCompat.getDrawable(requireContext(), R.drawable.unicorn)
		if (drawable == null) {
			Snackbar.make(listView, "Failed to load unicorn drawable", Snackbar.LENGTH_SHORT).show()
			return
		}

		val coreImage = DrawableImage(drawable, drawable.intrinsicWidth, drawable.intrinsicHeight)
		val drawableShape = Shape.DrawableShape(coreImage, tint = false, applyAlpha = true)

		val presets = listOf(
			Presets.festive(drawableShape),
			Presets.explode(drawableShape),
			Presets.parade(drawableShape),
			Presets.rain(drawableShape)
		)

		val randomPreset = presets[Random.nextInt(presets.size)]
		konfettiView.start(randomPreset)
	}

	private fun openLink(
		@StringRes url: Int,
		title: CharSequence?
	): Boolean = if (router.openExternalBrowser(getString(url), title)) {
		true
	} else {
		Snackbar.make(listView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
		false
	}
}
