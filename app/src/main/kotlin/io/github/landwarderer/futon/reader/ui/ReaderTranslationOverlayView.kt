package io.github.landwarderer.futon.reader.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.ai.domain.PageTranslationResult
import io.github.landwarderer.futon.ai.domain.TranslatedBubble
import io.github.landwarderer.futon.core.util.ext.copyToClipboard
import kotlin.math.max
import kotlin.math.min

class ReaderTranslationOverlayView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	@AttrRes defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

	interface Callback {
		fun onOpenTranscript(result: PageTranslationResult)
		fun onHideTranslationOverlay()
	}

	var callback: Callback? = null

	private val bubblesContainer = FrameLayout(context).apply {
		layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
		isClickable = false
		isFocusable = false
	}

	private val controlPill: LinearLayout
	private val statusSpinner: CircularProgressIndicator
	private val statusLabel: TextView
	private val transcriptButton: MaterialButton
	private val hideButton: MaterialButton

	private var currentResult: PageTranslationResult? = null
	private var currentImageSize: Pair<Int, Int>? = null

	init {
		clipChildren = false
		clipToPadding = false
		addView(bubblesContainer)

		val pillBackground = GradientDrawable().apply {
			shape = GradientDrawable.RECTANGLE
			cornerRadius = dp(24f)
			setColor(Color.parseColor("#E6141312"))
			setStroke(dp(1.2f).toInt(), Color.parseColor("#FEA628"))
		}

		controlPill = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			gravity = Gravity.CENTER_VERTICAL
			background = pillBackground
			elevation = dp(6f)
			setPadding(dp(12f).toInt(), dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt())
		}

		statusSpinner = CircularProgressIndicator(context).apply {
			isIndeterminate = true
			indicatorSize = dp(16f).toInt()
			trackThickness = dp(2f).toInt()
			setIndicatorColor(Color.parseColor("#FEA628"))
			isVisible = false
		}

		statusLabel = TextView(context).apply {
			setTextColor(Color.parseColor("#F1DFD5"))
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
			setPadding(dp(6f).toInt(), 0, dp(8f).toInt(), 0)
		}

		transcriptButton = MaterialButton(
			context,
			null,
			com.google.android.material.R.attr.materialButtonOutlinedStyle,
		).apply {
			text = context.getString(R.string.ai_view_transcript)
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
			setTextColor(Color.parseColor("#FEA628"))
			minHeight = dp(32f).toInt()
			minimumHeight = dp(32f).toInt()
			setPadding(dp(10f).toInt(), 0, dp(10f).toInt(), 0)
			insetTop = 0
			insetBottom = 0
			setOnClickListener {
				currentResult?.let { callback?.onOpenTranscript(it) }
			}
		}

		hideButton = MaterialButton(
			context,
			null,
			com.google.android.material.R.attr.materialButtonOutlinedStyle,
		).apply {
			text = context.getString(R.string.ai_hide_overlay)
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
			setTextColor(Color.parseColor("#F1DFD5"))
			strokeColor = android.content.res.ColorStateList.valueOf(Color.parseColor("#55A48C7F"))
			minHeight = dp(32f).toInt()
			minimumHeight = dp(32f).toInt()
			setPadding(dp(10f).toInt(), 0, dp(10f).toInt(), 0)
			insetTop = 0
			insetBottom = 0
			setOnClickListener {
				callback?.onHideTranslationOverlay()
			}
		}

		controlPill.addView(statusSpinner)
		controlPill.addView(statusLabel)
		controlPill.addView(transcriptButton)
		controlPill.addView(hideButton)

		val pillParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
			gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
			topMargin = dp(64f).toInt()
		}
		addView(controlPill, pillParams)
		isVisible = false
	}

	override fun onTouchEvent(event: MotionEvent?): Boolean = false

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
		super.onSizeChanged(w, h, oldw, oldh)
		if (w > 0 && h > 0) {
			currentResult?.let { renderBubbles(it.bubbles, currentImageSize) }
		}
	}

	fun setTopOffset(topInsetPx: Int) {
		(controlPill.layoutParams as? LayoutParams)?.let { lp ->
			lp.topMargin = topInsetPx + dp(12f).toInt()
			controlPill.layoutParams = lp
		}
	}

	fun showLoading() {
		isVisible = true
		bubblesContainer.removeAllViews()
		currentResult = null
		statusSpinner.isVisible = true
		statusLabel.text = context.getString(R.string.ai_translating_page)
		transcriptButton.isVisible = false
	}

	fun showResult(result: PageTranslationResult, imageDimensions: Pair<Int, Int>?) {
		currentResult = result
		currentImageSize = imageDimensions
		isVisible = true
		statusSpinner.isVisible = false
		val cacheTag = context.getString(if (result.fromCache) R.string.ai_cached_badge else R.string.ai_fresh_badge)
		statusLabel.text = "${context.getString(R.string.ai_translated_badge, result.bubbles.size)} · $cacheTag"
		transcriptButton.isVisible = result.bubbles.isNotEmpty() || result.fullTranscript.isNotBlank()
		post {
			renderBubbles(result.bubbles, imageDimensions)
		}
	}

	fun clearOverlay() {
		currentResult = null
		currentImageSize = null
		bubblesContainer.removeAllViews()
		isVisible = false
	}

	private fun renderBubbles(bubbles: List<TranslatedBubble>, imageDimensions: Pair<Int, Int>?) {
		bubblesContainer.removeAllViews()
		val containerW = width
		val containerH = height
		if (containerW <= 0 || containerH <= 0 || bubbles.isEmpty()) return

		val imgW = imageDimensions?.first?.toFloat() ?: containerW.toFloat()
		val imgH = imageDimensions?.second?.toFloat() ?: containerH.toFloat()
		val aspectRatio = imgH / max(1f, imgW)
		val isLongWebtoonStrip = aspectRatio > 2.4f

		if (isLongWebtoonStrip) {
			renderCompactWebtoonStack(bubbles, containerW, containerH)
			return
		}

		val scale = min(containerW / imgW, containerH / imgH)
		val drawnW = imgW * scale
		val drawnH = imgH * scale
		val offsetX = (containerW - drawnW) / 2f
		val offsetY = (containerH - drawnH) / 2f

		for (bubble in bubbles) {
			val text = bubble.translated.ifBlank { bubble.original }
			if (text.isBlank()) continue
			val minX = offsetX + (bubble.xmin.coerceIn(0, 960) / 1000f) * drawnW
			val maxX = offsetX + (bubble.xmax.coerceIn(bubble.xmin + 40, 1000) / 1000f) * drawnW
			val minY = offsetY + (bubble.ymin.coerceIn(0, 960) / 1000f) * drawnH
			val maxY = offsetY + (bubble.ymax.coerceIn(bubble.ymin + 40, 1000) / 1000f) * drawnH

			val boxW = max((maxX - minX).toInt(), dp(96f).toInt()).coerceAtMost((containerW * 0.72f).toInt())
			val minBoxH = dp(28f).toInt()
			val targetH = max((maxY - minY).toInt(), minBoxH)

			val view = createBubbleTextView(text, bubble)
			val lp = LayoutParams(boxW, LayoutParams.WRAP_CONTENT).apply {
				leftMargin = minX.toInt().coerceIn(dp(6f).toInt(), max(dp(6f).toInt(), containerW - boxW - dp(6f).toInt()))
				topMargin = minY.toInt().coerceIn(dp(8f).toInt(), max(dp(8f).toInt(), containerH - targetH - dp(8f).toInt()))
			}
			bubblesContainer.addView(view, lp)
		}
	}

	private fun renderCompactWebtoonStack(
		bubbles: List<TranslatedBubble>,
		containerW: Int,
		containerH: Int,
	) {
		val maxBubbles = min(bubbles.size, 8)
		var yCursor = dp(116f).toInt()
		val padSide = dp(16f).toInt()
		val boxWidth = (containerW * 0.76f).toInt().coerceAtMost(containerW - padSide * 2)
		for (i in 0 until maxBubbles) {
			val bubble = bubbles[i]
			val text = bubble.translated.ifBlank { bubble.original }
			if (text.isBlank()) continue
			val prefix = if (bubble.speaker.isNotBlank()) "${bubble.speaker}: " else ""
			val view = createBubbleTextView(prefix + text, bubble)
			val alignRight = i % 2 == 1
			val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
				width = LayoutParams.WRAP_CONTENT
				leftMargin = if (alignRight) max(padSide, containerW - boxWidth - padSide) else padSide
				topMargin = yCursor.coerceAtMost(max(dp(116f).toInt(), containerH - dp(96f).toInt()))
			}
			view.maxWidth = boxWidth
			bubblesContainer.addView(view, lp)
			yCursor += dp(58f).toInt()
			if (yCursor > containerH - dp(120f).toInt()) break
		}
	}

	private fun createBubbleTextView(displayText: String, bubble: TranslatedBubble): TextView {
		val bg = GradientDrawable().apply {
			shape = GradientDrawable.RECTANGLE
			cornerRadius = dp(12f)
			setColor(Color.parseColor("#F5FFFDF8"))
			setStroke(dp(1.5f).toInt(), Color.parseColor("#FEA628"))
		}
		return TextView(context).apply {
			text = displayText
			setTextColor(Color.parseColor("#181512"))
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
			setLineSpacing(0f, 1.08f)
			gravity = Gravity.CENTER
			background = bg
			elevation = dp(4f)
			setPadding(dp(8f).toInt())
			setOnClickListener {
				val payload = if (bubble.original.isNotBlank()) {
					"${bubble.original}\n-> ${bubble.translated}"
				} else {
					bubble.translated
				}
				context.copyToClipboard(context.getString(R.string.ai_translate_page), payload)
				currentResult?.let { callback?.onOpenTranscript(it) }
			}
		}
	}

	private fun dp(value: Float): Float =
		TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}
