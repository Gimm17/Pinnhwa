package io.github.landwarderer.futon.alternatives.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.alternatives.domain.LibraryBrokenSourcesUseCase.BrokenReason
import io.github.landwarderer.futon.alternatives.ui.LibrarySourceFixViewModel.ItemRow
import io.github.landwarderer.futon.alternatives.ui.LibrarySourceFixViewModel.Phase
import io.github.landwarderer.futon.core.model.getTitle
import io.github.landwarderer.futon.core.model.parcelable.ParcelableManga
import io.github.landwarderer.futon.core.nav.AppRouter
import io.github.landwarderer.futon.core.nav.router
import io.github.landwarderer.futon.core.ui.sheet.BaseAdaptiveSheet
import io.github.landwarderer.futon.core.util.ext.consume
import io.github.landwarderer.futon.core.util.ext.observe
import io.github.landwarderer.futon.core.util.ext.withArgs
import io.github.landwarderer.futon.databinding.ItemBrokenLibraryMangaBinding
import io.github.landwarderer.futon.databinding.SheetLibrarySourceFixBinding
import io.github.landwarderer.futon.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import io.github.landwarderer.futon.list.domain.ReadingProgress
import org.koitharu.kotatsu.parsers.model.Manga

@AndroidEntryPoint
class LibrarySourceFixSheet : BaseAdaptiveSheet<SheetLibrarySourceFixBinding>() {

	private val viewModel by viewModels<LibrarySourceFixViewModel>()
	private lateinit var adapter: BrokenMangaAdapter

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = SheetLibrarySourceFixBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: SheetLibrarySourceFixBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		adapter = BrokenMangaAdapter(viewModel::toggleSelection)
		binding.recyclerView.adapter = adapter

		val hasCategory = viewModel.initialCategoryId != NO_ID &&
			arguments?.getParcelableArrayList<ParcelableManga>(AppRouter.KEY_MANGA_LIST).isNullOrEmpty()
		binding.toggleScope.isVisible = hasCategory
		if (hasCategory) {
			binding.toggleScope.check(
				if (viewModel.uiState.value.scanAllFavourites) R.id.button_scope_all else R.id.button_scope_category,
			)
			binding.toggleScope.addOnButtonCheckedListener { _, checkedId, isChecked ->
				if (isChecked) {
					viewModel.setScopeAll(checkedId == R.id.button_scope_all)
				}
			}
		}

		binding.buttonAutoFix.setOnClickListener {
			if (viewModel.selectedManga().isEmpty()) {
				Toast.makeText(requireContext(), R.string.library_fix_select_at_least_one, Toast.LENGTH_SHORT).show()
			} else {
				viewModel.autoMigrateSelected()
			}
		}
		binding.buttonManual.setOnClickListener {
			val phase = viewModel.uiState.value.phase
			val targets = if (phase is Phase.Finished && phase.failedItems.isNotEmpty()) {
				phase.failedItems
			} else {
				viewModel.selectedManga()
			}
			if (targets.isEmpty()) {
				Toast.makeText(requireContext(), R.string.library_fix_select_at_least_one, Toast.LENGTH_SHORT).show()
				return@setOnClickListener
			}
			openManualReplacement(targets)
			dismiss()
		}
		binding.buttonClose.setOnClickListener { dismiss() }

		viewModel.uiState.observe(viewLifecycleOwner) { state ->
			renderState(binding, state)
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.root?.updatePadding(bottom = insets.getInsets(typeMask).bottom)
		return insets.consume(v, typeMask, bottom = true)
	}

	private fun renderState(binding: SheetLibrarySourceFixBinding, state: LibrarySourceFixViewModel.UiState) {
		adapter.submitList(state.rows)
		when (val phase = state.phase) {
			is Phase.Scanning -> {
				binding.progressBar.isVisible = true
				binding.progressBar.isIndeterminate = phase.total <= 0
				if (phase.total > 0) {
					binding.progressBar.max = phase.total
					binding.progressBar.setProgressCompat(phase.scanned, true)
					binding.textViewStatus.text = getString(
						R.string.library_fix_scanning,
						phase.scanned,
						phase.total,
						phase.brokenFound,
					)
				} else {
					binding.textViewStatus.setText(R.string.loading_)
				}
				binding.buttonAutoFix.isEnabled = false
				binding.buttonManual.isEnabled = false
				binding.toggleScope.isEnabled = false
			}

			is Phase.Ready -> {
				binding.progressBar.isVisible = false
				binding.toggleScope.isEnabled = true
				val hasItems = state.rows.isNotEmpty()
				binding.textViewStatus.text = if (hasItems) {
					getString(R.string.library_fix_found_count, state.rows.size, phase.totalScanned)
				} else {
					getString(R.string.library_fix_none_found, phase.totalScanned)
				}
				binding.buttonAutoFix.isVisible = hasItems
				binding.buttonAutoFix.isEnabled = hasItems
				binding.buttonManual.isVisible = hasItems
				binding.buttonManual.isEnabled = hasItems
				binding.buttonManual.setText(R.string.manual_choose_source)
			}

			is Phase.Migrating -> {
				binding.progressBar.isVisible = true
				binding.progressBar.isIndeterminate = false
				binding.progressBar.max = phase.total.coerceAtLeast(1)
				binding.progressBar.setProgressCompat(phase.done, true)
				binding.textViewStatus.text = getString(
					R.string.library_fix_migrating,
					phase.done + 1,
					phase.total,
					phase.currentTitle,
				)
				binding.buttonAutoFix.isEnabled = false
				binding.buttonManual.isEnabled = false
				binding.toggleScope.isEnabled = false
			}

			is Phase.Finished -> {
				binding.progressBar.isVisible = false
				binding.toggleScope.isEnabled = true
				binding.textViewStatus.text = getString(
					R.string.library_fix_summary,
					phase.succeeded,
					phase.failedItems.size,
				)
				val hasRemaining = phase.failedItems.isNotEmpty()
				binding.buttonAutoFix.isVisible = false
				binding.buttonManual.isVisible = hasRemaining
				binding.buttonManual.isEnabled = hasRemaining
				if (hasRemaining) {
					binding.buttonManual.text = getString(
						R.string.library_fix_manual_remaining,
						phase.failedItems.size,
					)
				}
			}
		}
	}

	private fun openManualReplacement(targets: List<Manga>) {
		if (targets.size == 1) {
			router.openAlternatives(targets.first())
		} else {
			router.openSourceReplacement(targets)
		}
	}

	private class BrokenMangaAdapter(
		private val onToggle: (Long) -> Unit,
	) : ListAdapter<ItemRow, BrokenMangaVH>(DIFF) {

		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BrokenMangaVH {
			val binding = ItemBrokenLibraryMangaBinding.inflate(
				LayoutInflater.from(parent.context),
				parent,
				false,
			)
			return BrokenMangaVH(binding, onToggle)
		}

		override fun onBindViewHolder(holder: BrokenMangaVH, position: Int) {
			holder.bind(getItem(position))
		}

		private companion object {
			val DIFF = object : DiffUtil.ItemCallback<ItemRow>() {
				override fun areItemsTheSame(oldItem: ItemRow, newItem: ItemRow) =
					oldItem.item.manga.id == newItem.item.manga.id

				override fun areContentsTheSame(oldItem: ItemRow, newItem: ItemRow) = oldItem == newItem
			}
		}
	}

	private class BrokenMangaVH(
		private val binding: ItemBrokenLibraryMangaBinding,
		private val onToggle: (Long) -> Unit,
	) : RecyclerView.ViewHolder(binding.root) {

		fun bind(row: ItemRow) {
			val ctx = binding.root.context
			val manga = row.item.manga
			binding.imageViewCover.setImageAsync(manga.coverUrl, manga)
			binding.textViewTitle.text = manga.title

			val migrated = row.migratedToSource
			if (migrated != null) {
				binding.textViewSubtitle.text = "✓ -> ${migrated.getTitle(ctx)} (${row.migratedChaptersCount} ch)"
			} else {
				val reasonStr = ctx.getString(
					when (row.item.reason) {
						BrokenReason.SOURCE_MISSING -> R.string.reason_source_missing
						BrokenReason.SOURCE_BROKEN -> R.string.reason_source_broken
						BrokenReason.SOURCE_DISABLED -> R.string.reason_source_disabled
						BrokenReason.SOURCE_DOWN -> R.string.reason_source_down
						BrokenReason.TITLE_NOT_FOUND -> R.string.reason_title_not_found
						BrokenReason.NO_CHAPTERS -> R.string.reason_no_chapters
						BrokenReason.LOAD_FAILED -> R.string.reason_load_failed
					},
				)
				val suffix = if (row.migratedFailed) " • ${ctx.getString(R.string.auto_fix_no_match)}" else ""
				binding.textViewSubtitle.text = "${manga.source.getTitle(ctx)} • $reasonStr$suffix"
			}

			val pct = row.item.historyPercent
			val chTotal = row.item.historyChaptersCount
			if (ReadingProgress.isValid(pct)) {
				val pctInt = ReadingProgress.percentToString(pct).toIntOrNull() ?: 0
				binding.textViewHistory.isVisible = true
				binding.textViewHistory.text = ctx.getString(R.string.progress_chapters_fmt, pctInt, chTotal)
			} else {
				binding.textViewHistory.isVisible = false
			}

			binding.checkbox.isChecked = row.isSelected
			binding.checkbox.isEnabled = row.migratedToSource == null
			binding.root.setOnClickListener { onToggle(manga.id) }
		}
	}

	companion object {
		private const val TAG = "LibrarySourceFixSheet"

		fun show(fm: FragmentManager, categoryId: Long) {
			LibrarySourceFixSheet().withArgs(1) {
				putLong(LibrarySourceFixViewModel.ARG_CATEGORY_ID, categoryId)
			}.show(fm, TAG)
		}

		fun showForSelection(fm: FragmentManager, manga: Collection<Manga>) {
			if (manga.isEmpty()) return
			LibrarySourceFixSheet().withArgs(1) {
				putParcelableArrayList(
					AppRouter.KEY_MANGA_LIST,
					manga.mapTo(ArrayList(manga.size)) { ParcelableManga(it, withDescription = false) },
				)
			}.show(fm, TAG)
		}
	}
}
