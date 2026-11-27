package io.github.landwarderer.futon.stats.ui.achievements

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.ui.BaseActivity
import io.github.landwarderer.futon.core.util.ShareHelper
import io.github.landwarderer.futon.core.util.ext.consume
import io.github.landwarderer.futon.core.util.ext.end
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.core.util.ext.start
import io.github.landwarderer.futon.databinding.ActivityAchievementsBinding
import io.github.landwarderer.futon.databinding.DialogWrappedPreviewBinding
import io.github.landwarderer.futon.databinding.ItemAchievementBadgeBinding
import io.github.landwarderer.futon.stats.domain.AchievementsDashboard
import io.github.landwarderer.futon.stats.ui.wrapped.WrappedCardRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@AndroidEntryPoint
class AchievementsActivity : BaseActivity<ActivityAchievementsBinding>() {

	private val viewModel: AchievementsViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityAchievementsBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)

		viewBinding.buttonWrapped.setOnClickListener {
			val dashboard = viewModel.uiState.value.dashboard ?: return@setOnClickListener
			openWrappedPreview(dashboard)
		}

		viewModel.uiState.observe(this) { state ->
			viewBinding.progressBar.isVisible = state.isLoading
			state.dashboard?.let(::bindDashboard)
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

	private fun bindDashboard(dashboard: AchievementsDashboard) {
		val snap = dashboard.snapshot
		viewBinding.textViewStreak.text = getString(R.string.current_streak_days, snap.streak.currentStreakDays)
		viewBinding.textViewPersona.text = dashboard.personaTitle

		val statusNote = getString(
			if (snap.streak.isActiveToday) R.string.active_today else R.string.streak_keep_alive,
		)
		viewBinding.textViewStreakSub.text =
			"${getString(R.string.best_streak_days, snap.streak.longestStreakDays)} · $statusNote"

		viewBinding.textViewHours.text = getString(R.string.total_reading_hours, snap.totalHours)
		viewBinding.textViewPages.text = getString(R.string.total_pages_read, snap.totalPagesRead)
		viewBinding.textViewSeries.text = getString(R.string.total_series_read, snap.totalSeriesRead)

		val metaParts = buildList {
			snap.topGenre?.let { add(getString(R.string.top_genre_label, it)) }
			snap.topMangaTitle?.let { add(getString(R.string.top_manga_label, it)) }
		}
		viewBinding.textViewTopMeta.text = metaParts.joinToString(" · ")
		viewBinding.textViewTopMeta.isVisible = metaParts.isNotEmpty()

		val unlockedCount = dashboard.achievements.count { it.isUnlocked }
		viewBinding.textViewBadgesHeader.text = getString(
			R.string.achievements_unlocked_progress,
			unlockedCount,
			dashboard.achievements.size,
		)

		val container = viewBinding.containerBadges
		container.removeAllViews()
		val inflater = LayoutInflater.from(this)
		val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
		for (badge in dashboard.achievements) {
			val itemBinding = ItemAchievementBadgeBinding.inflate(inflater, container, false)
			itemBinding.textViewTitle.text = badge.title
			itemBinding.textViewDescription.text = badge.description
			itemBinding.progressBadge.max = badge.targetValue.coerceAtLeast(1)
			itemBinding.progressBadge.progress = badge.currentValue.coerceIn(0, badge.targetValue)
			if (badge.isUnlocked) {
				itemBinding.cardBadge.strokeColor = Color.parseColor("#FEA628")
				itemBinding.cardBadge.alpha = 1f
				itemBinding.imageViewTrophy.alpha = 1f
				itemBinding.textViewStatus.text = badge.unlockedAt?.let {
					getString(R.string.achievement_unlocked_on, dateFormat.format(Date(it)))
				} ?: "${badge.currentValue}/${badge.targetValue}"
			} else {
				itemBinding.cardBadge.alpha = 0.78f
				itemBinding.imageViewTrophy.alpha = 0.35f
				itemBinding.textViewStatus.text = "${badge.currentValue} / ${badge.targetValue}"
			}
			container.addView(itemBinding.root)
		}
	}

	private fun openWrappedPreview(dashboard: AchievementsDashboard) {
		val previewBinding = DialogWrappedPreviewBinding.inflate(layoutInflater)
		val dialog = MaterialAlertDialogBuilder(this)
			.setTitle(R.string.wrapped_card_title)
			.setView(previewBinding.root)
			.setNegativeButton(android.R.string.cancel, null)
			.create()

		lifecycleScope.launch {
			val bitmap = withContext(Dispatchers.Default) {
				WrappedCardRenderer.render(dashboard)
			}
			previewBinding.imageViewPreview.setImageBitmap(bitmap)

			previewBinding.buttonShare.setOnClickListener {
				lifecycleScope.launch {
					val uri = withContext(Dispatchers.IO) {
						WrappedCardRenderer.writeCachePng(this@AchievementsActivity, bitmap)
					}
					ShareHelper(this@AchievementsActivity).shareImage(uri)
				}
			}

			previewBinding.buttonSaveGallery.setOnClickListener {
				lifecycleScope.launch {
					runCatching {
						withContext(Dispatchers.IO) {
							WrappedCardRenderer.saveToPictures(this@AchievementsActivity, bitmap)
						}
					}.onSuccess {
						Snackbar.make(viewBinding.scrollView, R.string.wrapped_saved_gallery, Snackbar.LENGTH_SHORT).show()
					}.onFailure { err ->
						Snackbar.make(
							viewBinding.scrollView,
							err.message ?: err.javaClass.simpleName,
							Snackbar.LENGTH_LONG,
						).show()
					}
				}
			}
		}

		dialog.show()
	}
}
