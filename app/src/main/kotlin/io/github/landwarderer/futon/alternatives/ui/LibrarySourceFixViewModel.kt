package io.github.landwarderer.futon.alternatives.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.alternatives.domain.AutoFixUseCase
import io.github.landwarderer.futon.alternatives.domain.LibraryBrokenSourcesUseCase
import io.github.landwarderer.futon.alternatives.domain.LibraryBrokenSourcesUseCase.BrokenLibraryItem
import io.github.landwarderer.futon.alternatives.domain.LibraryBrokenSourcesUseCase.BrokenReason
import io.github.landwarderer.futon.alternatives.domain.LibraryBrokenSourcesUseCase.ScanEvent
import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.model.parcelable.ParcelableManga
import io.github.landwarderer.futon.core.nav.AppRouter
import io.github.landwarderer.futon.core.ui.BaseViewModel
import io.github.landwarderer.futon.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class LibrarySourceFixViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val brokenSourcesUseCase: LibraryBrokenSourcesUseCase,
	private val autoFixUseCase: AutoFixUseCase,
	private val database: MangaDatabase,
) : BaseViewModel() {

	val initialCategoryId: Long = savedStateHandle.get<Long>(ARG_CATEGORY_ID) ?: NO_ID
	private val preselectedManga: List<Manga> = savedStateHandle
		.get<ArrayList<ParcelableManga>>(AppRouter.KEY_MANGA_LIST)
		?.map(ParcelableManga::manga)
		?.distinctBy(Manga::id)
		.orEmpty()

	data class ItemRow(
		val item: BrokenLibraryItem,
		val isSelected: Boolean,
		val migratedToSource: MangaSource? = null,
		val migratedChaptersCount: Int = 0,
		val migratedFailed: Boolean = false,
	)

	sealed interface Phase {
		data class Scanning(val scanned: Int, val total: Int, val brokenFound: Int) : Phase
		data class Ready(val totalScanned: Int) : Phase
		data class Migrating(val done: Int, val total: Int, val currentTitle: String) : Phase
		data class Finished(val succeeded: Int, val failedItems: List<Manga>) : Phase
	}

	data class UiState(
		val phase: Phase = Phase.Scanning(0, 0, 0),
		val rows: List<ItemRow> = emptyList(),
		val scanAllFavourites: Boolean = true,
	)

	private val _uiState = MutableStateFlow(
		UiState(scanAllFavourites = initialCategoryId == NO_ID),
	)
	val uiState = _uiState.asStateFlow()

	private var activeJob: Job? = null

	init {
		if (preselectedManga.isNotEmpty()) {
			loadPreselectedAndAutoFix()
		} else {
			startScan(scanAll = initialCategoryId == NO_ID)
		}
	}

	fun setScopeAll(scanAll: Boolean) {
		if (preselectedManga.isNotEmpty()) return
		if (_uiState.value.scanAllFavourites == scanAll && _uiState.value.phase !is Phase.Finished) {
			return
		}
		_uiState.update { it.copy(scanAllFavourites = scanAll) }
		startScan(scanAll)
	}

	fun startScan(scanAll: Boolean = _uiState.value.scanAllFavourites) {
		activeJob?.cancel()
		val categoryId = if (scanAll) NO_ID else initialCategoryId
		activeJob = launchJob(Dispatchers.IO) {
			_uiState.update { it.copy(phase = Phase.Scanning(0, 0, 0), rows = emptyList()) }
			brokenSourcesUseCase.scanFavourites(categoryId).collect { event ->
				when (event) {
					is ScanEvent.Progress -> {
						_uiState.update {
							it.copy(phase = Phase.Scanning(event.scanned, event.total, event.brokenFound))
						}
					}

					is ScanEvent.Completed -> {
						_uiState.update {
							it.copy(
								phase = Phase.Ready(event.totalScanned),
								rows = event.items.map { item -> ItemRow(item, isSelected = true) },
							)
						}
					}
				}
			}
		}
	}

	fun toggleSelection(mangaId: Long) {
		if (_uiState.value.phase is Phase.Migrating || _uiState.value.phase is Phase.Scanning) {
			return
		}
		_uiState.update { state ->
			state.copy(
				rows = state.rows.map { row ->
					if (row.item.manga.id == mangaId) row.copy(isSelected = !row.isSelected) else row
				},
			)
		}
	}

	fun selectedManga(): List<Manga> = _uiState.value.rows
		.filter { it.isSelected && it.migratedToSource == null }
		.map { it.item.manga }

	fun autoMigrateSelected() {
		val targets = selectedManga()
		if (targets.isEmpty()) return
		activeJob?.cancel()
		activeJob = launchJob(Dispatchers.IO) {
			var succeeded = 0
			val failed = ArrayList<Manga>()
			targets.forEachIndexed { idx, manga ->
				_uiState.update {
					it.copy(phase = Phase.Migrating(idx, targets.size, manga.title))
				}
				val res = runCatchingCancellable {
					autoFixUseCase.findAndMigrate(manga, skipIfHealthy = false)
				}.getOrNull()
				val migrated = res?.newManga
				if (migrated != null) {
					succeeded++
					_uiState.update { state ->
						state.copy(
							rows = state.rows.map { row ->
								if (row.item.manga.id == manga.id) {
									row.copy(
										migratedToSource = migrated.source,
										migratedChaptersCount = res.newChaptersCount,
										migratedFailed = false,
									)
								} else {
									row
								}
							},
						)
					}
				} else {
					failed.add(manga)
					_uiState.update { state ->
						state.copy(
							rows = state.rows.map { row ->
								if (row.item.manga.id == manga.id) {
									row.copy(migratedFailed = true)
								} else {
									row
								}
							},
						)
					}
				}
			}
			_uiState.update { it.copy(phase = Phase.Finished(succeeded, failed)) }
		}
	}

	private fun loadPreselectedAndAutoFix() {
		activeJob?.cancel()
		activeJob = launchJob(Dispatchers.IO) {
			val items = preselectedManga.map { manga ->
				val history = database.getHistoryDao().find(manga.id)
				BrokenLibraryItem(
					manga = manga,
					reason = BrokenReason.SOURCE_DOWN,
					historyChaptersCount = history?.chaptersCount ?: 0,
					historyPercent = history?.percent ?: -1f,
				)
			}
			_uiState.update {
				it.copy(rows = items.map { item -> ItemRow(item, isSelected = true) })
			}
			autoMigrateSelected()
		}
	}

	companion object {
		const val ARG_CATEGORY_ID = "category_id"
	}
}
