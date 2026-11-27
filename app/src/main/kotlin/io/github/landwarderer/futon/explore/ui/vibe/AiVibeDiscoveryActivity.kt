package io.github.landwarderer.futon.explore.ui.vibe

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.ai.domain.AiNotConfiguredException
import io.github.landwarderer.futon.core.nav.router
import io.github.landwarderer.futon.core.ui.BaseActivity
import io.github.landwarderer.futon.core.util.ext.consume
import io.github.landwarderer.futon.core.util.ext.end
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.core.util.ext.start
import io.github.landwarderer.futon.databinding.ActivityAiVibeBinding
import io.github.landwarderer.futon.databinding.ItemAiVibeRecommendationBinding

@AndroidEntryPoint
class AiVibeDiscoveryActivity : BaseActivity<ActivityAiVibeBinding>() {

	private val viewModel: AiVibeDiscoveryViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityAiVibeBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)

		bindPresetChip(viewBinding.chipRegression, R.string.ai_vibe_chip_regression)
		bindPresetChip(viewBinding.chipMurim, R.string.ai_vibe_chip_murim)
		bindPresetChip(viewBinding.chipVillainess, R.string.ai_vibe_chip_villainess)
		bindPresetChip(viewBinding.chipPsychological, R.string.ai_vibe_chip_psychological)
		bindPresetChip(viewBinding.chipDarkFantasy, R.string.ai_vibe_chip_dark_fantasy)

		viewBinding.buttonFind.setOnClickListener {
			val prompt = viewBinding.editTextPrompt.text?.toString().orEmpty().trim()
			if (prompt.isEmpty()) {
				Snackbar.make(viewBinding.scrollView, R.string.ai_vibe_empty_prompt, Snackbar.LENGTH_SHORT).show()
			} else {
				viewModel.searchByVibe(prompt)
			}
		}

		viewBinding.buttonMatchTaste.setOnClickListener {
			viewModel.matchMyTaste()
		}

		viewBinding.buttonConfigureAi.setOnClickListener {
			router.openAiSettings()
		}

		viewModel.uiState.observe(this) { state ->
			viewBinding.progressBar.isVisible = state.isLoading
			viewBinding.buttonFind.isEnabled = !state.isLoading
			viewBinding.buttonMatchTaste.isEnabled = !state.isLoading

			val err = state.error
			viewBinding.cardError.isVisible = err != null
			if (err != null) {
				viewBinding.textViewError.text = if (err.message == "LIBRARY_EMPTY") {
					getString(R.string.ai_vibe_no_library_data)
				} else {
					err.message ?: err.javaClass.simpleName
				}
				viewBinding.buttonConfigureAi.isVisible = err is AiNotConfiguredException
			}

			renderResults(state)
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		val bars = insets.getInsets(typeMask)
		viewBinding.appbar.updatePaddingRelative(
			start = bars.start(v),
			top = bars.top,
			end = bars.end(v),
		)
		viewBinding.scrollView.updatePadding(
			left = bars.left,
			right = bars.right,
			bottom = bars.bottom,
		)
		return insets.consume(v, typeMask)
	}

	private fun bindPresetChip(chip: View, textResId: Int) {
		chip.setOnClickListener {
			val text = getString(textResId)
			viewBinding.editTextPrompt.setText(text)
			viewModel.searchByVibe(text)
		}
	}

	private fun renderResults(state: AiVibeDiscoveryViewModel.UiState) {
		val container = viewBinding.containerResults
		container.removeAllViews()
		val inflater = LayoutInflater.from(this)
		for (item in state.items) {
			val card = ItemAiVibeRecommendationBinding.inflate(inflater, container, false)
			card.textViewTitle.text = item.title
			card.textViewMatch.text = getString(R.string.ai_vibe_match_percent, item.vibeMatchScore.coerceIn(50, 100))
			card.textViewTags.text = item.tags.joinToString(" · ")
			card.textViewTags.isVisible = item.tags.isNotEmpty()
			card.textViewReason.text = item.reason
			card.buttonSearchSources.setOnClickListener {
				router.openSearch(item.searchQuery.ifBlank { item.title })
			}
			container.addView(card.root)
		}
	}
}
