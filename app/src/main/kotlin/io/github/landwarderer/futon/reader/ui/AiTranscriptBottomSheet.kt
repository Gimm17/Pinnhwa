package io.github.landwarderer.futon.reader.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.activityViewModels
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.ai.domain.TranslatedBubble
import io.github.landwarderer.futon.core.ui.sheet.BaseAdaptiveSheet
import io.github.landwarderer.futon.core.util.ext.consume
import io.github.landwarderer.futon.core.util.ext.copyToClipboard
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.databinding.ItemAiBubbleTranscriptBinding
import io.github.landwarderer.futon.databinding.SheetAiTranscriptBinding
import kotlinx.serialization.json.Json

class AiTranscriptBottomSheet : BaseAdaptiveSheet<SheetAiTranscriptBinding>() {

	private val readerViewModel: ReaderViewModel by activityViewModels()

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?): SheetAiTranscriptBinding {
		return SheetAiTranscriptBinding.inflate(inflater, container, false)
	}

	override fun onViewBindingCreated(binding: SheetAiTranscriptBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)

		binding.buttonCopyAll.setOnClickListener {
			val text = readerViewModel.translationState.value.result?.fullTranscript.orEmpty()
			if (text.isNotBlank()) {
				binding.root.context.copyToClipboard(getString(R.string.ai_transcript_title), text)
				Toast.makeText(binding.root.context, R.string.ai_copied, Toast.LENGTH_SHORT).show()
			}
		}

		binding.buttonRetranslate.setOnClickListener {
			readerViewModel.retranslateCurrentOverlay()
			dismiss()
		}

		readerViewModel.translationState.observe(viewLifecycleOwner) { state ->
			val result = state.result ?: return@observe
			val sourceTag = getString(if (result.fromCache) R.string.ai_cached_badge else R.string.ai_fresh_badge)
			binding.textViewSubtitle.text = "${result.targetLanguage} · $sourceTag"
			renderBubbles(binding, result.bubbles)
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.scrollView?.updatePadding(bottom = insets.getInsets(typeMask).bottom)
		return insets.consume(v, typeMask, bottom = true)
	}

	private fun renderBubbles(binding: SheetAiTranscriptBinding, bubbles: List<TranslatedBubble>) {
		val container = binding.containerBubbles
		container.removeAllViews()
		val inflater = LayoutInflater.from(container.context)
		bubbles.forEachIndexed { idx, bubble ->
			val itemBinding = ItemAiBubbleTranscriptBinding.inflate(inflater, container, false)
			val speakerLabel = if (bubble.speaker.isNotBlank()) {
				"#${idx + 1} · ${bubble.speaker}"
			} else {
				"#${idx + 1}"
			}
			itemBinding.textViewSpeaker.text = speakerLabel
			itemBinding.textViewTranslated.text = bubble.translated.ifBlank { bubble.original }
			itemBinding.textViewOriginal.text = bubble.original
			itemBinding.textViewOriginal.isVisible = bubble.original.isNotBlank() && bubble.original != bubble.translated
			itemBinding.root.setOnClickListener {
				container.context.copyToClipboard(getString(R.string.ai_translate_page), bubble.translated)
				Toast.makeText(container.context, R.string.ai_copied, Toast.LENGTH_SHORT).show()
			}
			container.addView(itemBinding.root)
		}
	}

	companion object {
		const val TAG = "AiTranscriptBottomSheet"
	}
}
