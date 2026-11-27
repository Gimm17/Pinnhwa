package io.github.landwarderer.futon.alternatives.domain

import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.db.entity.toMangaChapter
import io.github.landwarderer.futon.core.model.chaptersCount
import io.github.landwarderer.futon.core.model.parcelable.ParcelableManga
import io.github.landwarderer.futon.core.model.primaryLanguage
import io.github.landwarderer.futon.core.parser.MangaDataRepository
import io.github.landwarderer.futon.core.parser.MangaRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

private const val MIN_AUTO_SIMILARITY = 0.72f
private const val STRONG_AUTO_SIMILARITY = 0.90f
private const val AUTO_FIX_TIMEOUT_MS = 35_000L

class AutoFixUseCase @Inject constructor(
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val alternativesUseCase: AlternativesUseCase,
	private val migrateUseCase: MigrateUseCase,
	private val mangaDataRepository: MangaDataRepository,
	private val database: MangaDatabase,
) {

	data class AutoFixResult(
		val oldManga: Manga,
		val newManga: Manga?,
		val oldChaptersCount: Int,
		val newChaptersCount: Int,
		val preservedChapterTitle: String?,
	)

	suspend operator fun invoke(mangaId: Long): Pair<Manga, Manga?> {
		val seed = checkNotNull(
			mangaDataRepository.findMangaById(mangaId, withChapters = true),
		) { "Manga $mangaId not found" }
		val res = findAndMigrate(seed, skipIfHealthy = true)
		return res.oldManga to res.newManga
	}

	/**
	 * Finds the healthiest, most complete alternative source matching [manga], migrates favorites,
	 * reading history, bookmarks, tracking and scrobbling onto it, and returns the outcome.
	 */
	suspend fun findAndMigrate(
		manga: Manga,
		skipIfHealthy: Boolean = false,
	): AutoFixResult {
		val dbSeed = mangaDataRepository.findMangaById(manga.id, withChapters = true)
		val seed = (dbSeed ?: manga).getDetailsSafe()
		val history = database.getHistoryDao().find(seed.id)
		val cachedChapter = history?.let {
			database.getChaptersDao().find(seed.id, it.chapterId)?.toMangaChapter()
		}
		val expectedMinChapters = maxOf(
			seed.chapters?.size ?: 0,
			dbSeed?.chapters?.size ?: 0,
			history?.chaptersCount ?: 0,
		)

		if (skipIfHealthy && seed.isHealthy()) {
			return AutoFixResult(
				oldManga = seed,
				newManga = null,
				oldChaptersCount = expectedMinChapters,
				newChaptersCount = expectedMinChapters,
				preservedChapterTitle = cachedChapter?.title,
			)
		}

		val sameLangFirst = seed.source.primaryLanguage != null
		val replacement = findBestHealthyAlternative(seed, expectedMinChapters, sameLanguageOnly = sameLangFirst)
			?: if (sameLangFirst) {
				findBestHealthyAlternative(seed, expectedMinChapters, sameLanguageOnly = false)
			} else {
				null
			}
			?: throw NoAlternativesException(ParcelableManga(seed))

		migrateUseCase(seed, replacement)
		val updatedHistory = database.getHistoryDao().find(replacement.id)
		val preservedTitle = updatedHistory?.let { h ->
			replacement.chapters?.firstOrNull { it.id == h.chapterId }?.title
		} ?: cachedChapter?.title

		return AutoFixResult(
			oldManga = seed,
			newManga = replacement,
			oldChaptersCount = expectedMinChapters,
			newChaptersCount = replacement.chaptersCount(),
			preservedChapterTitle = preservedTitle,
		)
	}

	private suspend fun findBestHealthyAlternative(
		seed: Manga,
		expectedMinChapters: Int,
		sameLanguageOnly: Boolean,
	): Manga? {
		val scopeOptions = alternativesUseCase.getSourceScopeOptions(
			ref = seed.source,
			sameLanguageOnly = sameLanguageOnly,
		)
		val sources = alternativesUseCase.getCandidateSources(
			ref = seed.source,
			sourceScope = scopeOptions.defaultScope,
			sameLanguageOnly = sameLanguageOnly,
		)
		if (sources.isEmpty()) return null

		val candidates = withTimeoutOrNull(AUTO_FIX_TIMEOUT_MS) {
			channelFlow {
				for (source in sources) {
					launch {
						val bestFromSource = alternativesUseCase.searchSource(
							manga = seed,
							source = source,
							query = seed.title,
							loadDetails = true,
						).toList()
							.map { it to SourceReplacementMatching.titleSimilarity(it, seed) }
							.filter { (candidate, sim) ->
								sim >= MIN_AUTO_SIMILARITY && candidate.chaptersCount() > 0
							}
							.sortedWith(
								compareByDescending<Pair<Manga, Float>> { (_, sim) -> sim >= STRONG_AUTO_SIMILARITY }
									.thenByDescending { (candidate, _) -> candidate.chaptersCount() }
									.thenByDescending { (_, sim) -> sim },
							)
						for ((candidate, sim) in bestFromSource.take(2)) {
							if (candidate.isHealthy()) {
								send(ScoredHealthyCandidate(candidate, sim))
								break
							}
						}
					}
				}
			}.runningFold(emptyList<ScoredHealthyCandidate>()) { acc, item ->
				acc + item
			}.takeWhile { list ->
				// Stop early once we have at least 3 verified healthy strong matches with complete chapters.
				val strongComplete = list.count {
					it.similarity >= STRONG_AUTO_SIMILARITY &&
						it.manga.chaptersCount() >= expectedMinChapters
				}
				strongComplete < 3
			}.let { flow ->
				var latest: List<ScoredHealthyCandidate> = emptyList()
				flow.collect { latest = it }
				latest
			}
		}.orEmpty()

		return candidates.maxWithOrNull(
			compareBy<ScoredHealthyCandidate> { expectedMinChapters == 0 || it.manga.chaptersCount() >= expectedMinChapters }
				.thenBy { it.similarity >= STRONG_AUTO_SIMILARITY }
				.thenBy { it.manga.chaptersCount() }
				.thenBy { it.similarity },
		)?.manga
	}

	private suspend fun Manga.isHealthy(): Boolean = runCatchingCancellable {
		val repo = mangaRepositoryFactory.create(source)
		val details = if (!chapters.isNullOrEmpty()) this else repo.getDetails(this)
		val list = details.chapters ?: return@runCatchingCancellable false
		if (list.isEmpty()) return@runCatchingCancellable false
		val firstPageUrl = repo.getPageUrl(repo.getPages(list.first()).first())
		if (firstPageUrl.toHttpUrlOrNull() == null) return@runCatchingCancellable false
		if (list.size > 1) {
			val lastPageUrl = repo.getPageUrl(repo.getPages(list.last()).first())
			if (lastPageUrl.toHttpUrlOrNull() == null) return@runCatchingCancellable false
		}
		true
	}.getOrDefault(false)

	private suspend fun Manga.getDetailsSafe() = runCatchingCancellable {
		if (!chapters.isNullOrEmpty()) this else mangaRepositoryFactory.create(source).getDetails(this)
	}.getOrDefault(this)

	private data class ScoredHealthyCandidate(
		val manga: Manga,
		val similarity: Float,
	)

	class NoAlternativesException(val seed: ParcelableManga) : NoSuchElementException()
}
