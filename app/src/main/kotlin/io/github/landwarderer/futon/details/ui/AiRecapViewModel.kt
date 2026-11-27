package io.github.landwarderer.futon.details.ui

import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.landwarderer.futon.ai.domain.AiRecapUseCase
import io.github.landwarderer.futon.ai.domain.MangaRecapResult
import io.github.landwarderer.futon.core.model.parcelable.ParcelableManga
import io.github.landwarderer.futon.core.nav.AppRouter
import io.github.landwarderer.futon.core.parser.MangaRepository
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.ui.BaseViewModel
import io.github.landwarderer.futon.core.util.ext.require
import io.github.landwarderer.futon.history.data.HistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class AiRecapViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val aiRecapUseCase: AiRecapUseCase,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val historyRepository: HistoryRepository,
	private val settings: AppSettings,
) : BaseViewModel() {

	val manga: Manga = savedStateHandle.require<ParcelableManga>(AppRouter.KEY_MANGA).manga
	private val explicitChapterId: Long = savedStateHandle.get<Long>(KEY_CHAPTER_ID) ?: 0L

	data class UiState(
		val isLoading: Boolean = true,
		val targetLanguage: String = "Bahasa Indonesia",
		val result: MangaRecapResult? = null,
		val error: Throwable? = null,
	)

	val uiState = MutableStateFlow(UiState(targetLanguage = settings.aiTargetLanguage))

	init {
		loadRecap(forceRefresh = false)
	}

	fun setLanguageAndReload(language: String) {
		val clean = language.trim()
		if (clean.isEmpty()) return
		settings.aiTargetLanguage = clean
		loadRecap(forceRefresh = false)
	}

	fun currentLanguage(): String = settings.aiTargetLanguage

	fun loadRecap(forceRefresh: Boolean) {
		val lang = settings.aiTargetLanguage
		launchJob(Dispatchers.IO) {
			uiState.value = UiState(isLoading = true, targetLanguage = lang)
			runCatchingCancellable {
				val fullManga = if (manga.chapters.isNullOrEmpty() || manga.description.isNullOrBlank()) {
					runCatchingCancellable {
						mangaRepositoryFactory.create(manga.source).getDetails(manga)
					}.getOrDefault(manga)
				} else {
					manga
				}
				val chapters = fullManga.chapters.orEmpty()
				val chapterId = if (explicitChapterId != 0L) {
					explicitChapterId
				} else {
					historyRepository.getOne(fullManga)?.chapterId ?: 0L
				}
				aiRecapUseCase.generateRecap(
					manga = fullManga,
					chapters = chapters,
					upToChapterId = chapterId,
					forceRefresh = forceRefresh,
				)
			}.onSuccess { recap ->
				uiState.value = UiState(isLoading = false, targetLanguage = lang, result = recap)
			}.onFailure { err ->
				uiState.value = UiState(isLoading = false, targetLanguage = lang, error = err)
			}
		}
	}

	companion object {
		const val KEY_CHAPTER_ID = "chapter_id"
	}
}
