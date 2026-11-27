package io.github.landwarderer.futon.details.ui

import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.ai.domain.AiNotConfiguredException
import io.github.landwarderer.futon.core.nav.router
import io.github.landwarderer.futon.core.ui.sheet.BaseAdaptiveSheet
import io.github.landwarderer.futon.core.util.ext.consume
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.databinding.ItemAiRecapCharacterBinding
import io.github.landwarderer.futon.databinding.SheetAiRecapBinding

@AndroidEntryPoint
class AiRecapBottomSheet : BaseAdaptiveSheet<SheetAiRecapBinding>() {

	private val viewModel: AiRecapViewModel by viewModels()

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetAiRecapBinding {
		return SheetAiRecapBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetAiRecapBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.textViewTitle.text = viewModel.manga.title

		binding.buttonRefresh.setOnClickListener {
			viewModel.loadRecap(forceRefresh = true)
		}
		binding.buttonLanguage.setOnClickListener {
			showQuickLanguageDialog()
		}
		binding.buttonConfigureAi.setOnClickListener {
			router.openAiSettings()
			dismiss()
		}

		viewModel.uiState.observe(viewLifecycleOwner) { state ->
			binding.progressBar.isVisible = state.isLoading
			binding.buttonRefresh.isEnabled = !state.isLoading
			binding.buttonLanguage.isEnabled = !state.isLoading
			binding.buttonLanguage.text = getString(R.string.ai_recap_language_button, state.targetLanguage)
			binding.containerContent.isVisible = state.result != null
			binding.textViewError.isVisible = state.error != null
			binding.buttonConfigureAi.isVisible = state.error is AiNotConfiguredException

			if (state.isLoading) {
				binding.textViewSubtitle.setText(R.string.ai_recap_generating)
			}

			state.error?.let { err ->
				binding.textViewSubtitle.text = getString(R.string.ai_story_recap)
				binding.textViewError.text = err.message ?: err.javaClass.simpleName
			}

			state.result?.let { result ->
				val cacheBadge = getString(if (result.fromCache) R.string.ai_cached_badge else R.string.ai_fresh_badge)
				val baseSubtitle = if (result.upToChapterTitle.isNotBlank()) {
					getString(R.string.ai_recap_subtitle_chapter, result.upToChapterTitle)
				} else {
					getString(R.string.ai_recap_subtitle_premise)
				}
				binding.textViewSubtitle.text = "$baseSubtitle · $cacheBadge"
				binding.textViewSummary.text = result.summary

				binding.cardKeyEvents.isVisible = result.keyEvents.isNotEmpty()
				renderKeyEvents(binding.containerKeyEvents, result.keyEvents)

				binding.textViewCharactersHeader.isVisible = result.characters.isNotEmpty()
				binding.containerCharacters.isVisible = result.characters.isNotEmpty()
				binding.containerCharacters.removeAllViews()
				val inflater = LayoutInflater.from(binding.containerCharacters.context)
				result.characters.forEach { character ->
					val charBinding = ItemAiRecapCharacterBinding.inflate(
						inflater,
						binding.containerCharacters,
						false,
					)
					charBinding.textViewName.text = character.name
					charBinding.textViewRole.text = character.role
					charBinding.textViewRole.isVisible = character.role.isNotBlank()
					charBinding.textViewStatus.text = character.status
					charBinding.textViewStatus.isVisible = character.status.isNotBlank()
					binding.containerCharacters.addView(charBinding.root)
				}

				val hasCliffhanger = result.cliffhangerHook.isNotBlank()
				binding.cardCliffhanger.isVisible = hasCliffhanger
				binding.textViewCliffhanger.text = result.cliffhangerHook
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.scrollView?.updatePadding(bottom = insets.getInsets(typeMask).bottom)
		return insets.consume(v, typeMask, bottom = true)
	}

	private fun renderKeyEvents(container: LinearLayout, events: List<String>) {
		container.removeAllViews()
		val ctx = container.context
		events.forEachIndexed { index, event ->
			val row = LinearLayout(ctx).apply {
				orientation = LinearLayout.HORIZONTAL
				setPadding(0, dp(4f), 0, dp(6f))
			}
			val numView = TextView(ctx).apply {
				text = "${index + 1}."
				setTextColor(Color.parseColor("#FEA628"))
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
				minWidth = dp(24f)
			}
			val bodyView = TextView(ctx).apply {
				text = event
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
				setLineSpacing(0f, 1.25f)
				setTextIsSelectable(true)
			}
			row.addView(numView)
			row.addView(bodyView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
			container.addView(row)
		}
	}

	private fun showQuickLanguageDialog() {
		val ctx = context ?: return
		val options = arrayOf(
			"Bahasa Indonesia",
			"Bahasa Indonesia santai",
			"English",
			"Custom…",
		)
		MaterialAlertDialogBuilder(ctx)
			.setTitle(R.string.ai_target_language_title)
			.setItems(options) { _, which ->
				if (which == options.lastIndex) {
					showCustomLanguageInputDialog()
				} else {
					viewModel.setLanguageAndReload(options[which])
				}
			}
			.show()
	}

	private fun showCustomLanguageInputDialog() {
		val ctx = context ?: return
		val input = EditText(ctx).apply {
			setHint(R.string.ai_custom_language_hint)
			setText(viewModel.currentLanguage())
			setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
		}
		MaterialAlertDialogBuilder(ctx)
			.setTitle(R.string.ai_custom_language_title)
			.setView(input)
			.setPositiveButton(android.R.string.ok) { _, _ ->
				val text = input.text?.toString().orEmpty().trim()
				if (text.isNotEmpty()) {
					viewModel.setLanguageAndReload(text)
				}
			}
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun dp(value: Float): Int =
		TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
}
