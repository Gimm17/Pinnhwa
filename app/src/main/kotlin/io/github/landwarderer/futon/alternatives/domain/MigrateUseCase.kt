package io.github.landwarderer.futon.alternatives.domain

import androidx.room.withTransaction
import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.db.entity.toMangaChapter
import io.github.landwarderer.futon.core.db.entity.toMangaChapters
import io.github.landwarderer.futon.core.model.getPreferredBranch
import io.github.landwarderer.futon.core.parser.MangaDataRepository
import io.github.landwarderer.futon.core.parser.MangaRepository
import io.github.landwarderer.futon.details.domain.ProgressUpdateUseCase
import io.github.landwarderer.futon.history.data.HistoryEntity
import io.github.landwarderer.futon.history.data.toMangaHistory
import io.github.landwarderer.futon.scrobbling.common.domain.Scrobbler
import io.github.landwarderer.futon.scrobbling.common.domain.model.ScrobblingStatus
import io.github.landwarderer.futon.tracker.data.TrackEntity
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.roundToInt

class MigrateUseCase @Inject constructor(
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val mangaDataRepository: MangaDataRepository,
	private val database: MangaDatabase,
	private val progressUpdateUseCase: ProgressUpdateUseCase,
	private val scrobblersProvider: Provider<Set<@JvmSuppressWildcards Scrobbler>>,
) {
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler> by lazy { scrobblersProvider.get() }

	suspend operator fun invoke(
		oldManga: Manga,
		newManga: Manga,
	) {
		val oldDetails = resolveOldMangaDetails(oldManga)
		val newDetails = if (newManga.chapters.isNullOrEmpty()) {
			mangaRepositoryFactory.create(newManga.source).getDetails(newManga)
		} else {
			newManga
		}
		mangaDataRepository.storeManga(newDetails, replaceExisting = true)
		database.withTransaction {
			// Replace favorites across all categories
			val favoritesDao = database.getFavouritesDao()
			val oldFavourites = favoritesDao.findAllRaw(oldDetails.id)
			if (oldFavourites.isNotEmpty()) {
				favoritesDao.delete(oldManga.id)
				for (f in oldFavourites) {
					favoritesDao.upsert(f.copy(mangaId = newDetails.id))
				}
			}

			// Preserve reading preferences (reader mode, color filter)
			val preferencesDao = database.getPreferencesDao()
			if (oldDetails.id != newDetails.id && preferencesDao.find(newDetails.id) == null) {
				preferencesDao.find(oldDetails.id)?.let { oldPref ->
					preferencesDao.upsert(oldPref.copy(mangaId = newDetails.id))
				}
			}

			// Preserve history chapter & reading progress
			val historyDao = database.getHistoryDao()
			val oldHistory = historyDao.find(oldDetails.id)
			val cachedOldChapter = if (oldHistory != null) {
				database.getChaptersDao().find(oldDetails.id, oldHistory.chapterId)?.toMangaChapter()
			} else {
				null
			}
			val newHistory = if (oldHistory != null) {
				val mapped = makeNewHistory(oldDetails, newDetails, oldHistory, cachedOldChapter)
				historyDao.delete(oldDetails.id)
				historyDao.upsert(mapped)
				database.getStatsDao().move(oldDetails.id, newDetails.id)
				mapped
			} else {
				null
			}

			// Preserve bookmarks matched by chapter number/index
			if (oldDetails.id != newDetails.id) {
				migrateBookmarks(oldDetails, newDetails)
			}

			// Preserve tracking
			val tracksDao = database.getTracksDao()
			val oldTrack = tracksDao.find(oldDetails.id)
			if (oldTrack != null) {
				val lastChapter = newDetails.chapters?.lastOrNull()
				val newTrack = TrackEntity(
					mangaId = newDetails.id,
					lastChapterId = lastChapter?.id ?: 0L,
					newChapters = 0,
					lastCheckTime = System.currentTimeMillis(),
					lastChapterDate = lastChapter?.uploadDate ?: 0L,
					lastResult = TrackEntity.RESULT_EXTERNAL_MODIFICATION,
					lastError = null,
				)
				tracksDao.delete(oldDetails.id)
				tracksDao.upsert(newTrack)
			}

			// Preserve scrobbling
			for (scrobbler in scrobblers) {
				if (!scrobbler.isEnabled) continue
				val prevInfo = scrobbler.getScrobblingInfoOrNull(oldDetails.id) ?: continue
				scrobbler.unregisterScrobbling(oldDetails.id)
				scrobbler.linkManga(newDetails.id, prevInfo.targetId)
				scrobbler.updateScrobblingInfo(
					mangaId = newDetails.id,
					rating = prevInfo.rating,
					status = prevInfo.status ?: when {
						newHistory == null -> ScrobblingStatus.PLANNED
						newHistory.percent >= 1f -> ScrobblingStatus.COMPLETED
						else -> ScrobblingStatus.READING
					},
					comment = prevInfo.comment,
				)
				if (newHistory != null) {
					scrobbler.scrobble(
						manga = newDetails,
						chapterId = newHistory.chapterId,
					)
				}
			}
		}
		runCatchingCancellable {
			progressUpdateUseCase(newDetails)
		}
	}

	private suspend fun resolveOldMangaDetails(oldManga: Manga): Manga {
		if (!oldManga.chapters.isNullOrEmpty()) {
			return oldManga
		}
		val remote = runCatchingCancellable {
			mangaRepositoryFactory.create(oldManga.source).getDetails(oldManga)
		}.getOrNull()
		if (remote != null && !remote.chapters.isNullOrEmpty()) {
			return remote
		}
		val cachedChapters = runCatchingCancellable {
			database.getChaptersDao().findAll(oldManga.id).toMangaChapters()
		}.getOrNull()?.takeIf { it.isNotEmpty() }
		return if (cachedChapters != null) {
			oldManga.copy(chapters = cachedChapters)
		} else {
			remote ?: oldManga
		}
	}

	private suspend fun migrateBookmarks(oldManga: Manga, newManga: Manga) {
		val bookmarksDao = database.getBookmarksDao()
		val oldBookmarks = bookmarksDao.findForManga(oldManga.id)
		if (oldBookmarks.isEmpty()) return
		val newChapters = newManga.chapters.orEmpty()
		if (newChapters.isEmpty()) return
		val oldChapters = oldManga.chapters.orEmpty()
		val migrated = oldBookmarks.map { bookmark ->
			val oldChapter = oldChapters.firstOrNull { it.id == bookmark.chapterId }
			val targetChapter = if (oldChapter != null) {
				HistoryChapterMapper.findMatchingChapter(
					oldChapter = oldChapter,
					oldIndex = oldChapters.indexOf(oldChapter),
					newChapters = newChapters,
				)
			} else {
				newChapters[(newChapters.lastIndex * bookmark.percent.coerceIn(0f, 1f)).roundToInt()]
			}
			bookmark.copy(
				mangaId = newManga.id,
				chapterId = targetChapter.id,
			)
		}
		bookmarksDao.deleteForManga(oldManga.id)
		bookmarksDao.upsert(migrated)
	}

	private fun makeNewHistory(
		oldManga: Manga,
		newManga: Manga,
		history: HistoryEntity,
		cachedOldChapter: MangaChapter?,
	): HistoryEntity {
		val oldChaptersList = oldManga.chapters.orEmpty()
		val oldBranch = if (oldChaptersList.isNotEmpty()) {
			oldManga.getPreferredBranch(history.toMangaHistory())
		} else {
			null
		}
		val oldBranchChapters = if (oldChaptersList.isNotEmpty()) {
			oldManga.getChapters(oldBranch) ?: oldChaptersList
		} else {
			emptyList()
		}

		val newAllChapters = checkNotNull(newManga.chapters)
		val groupedNew = newAllChapters.groupBy { it.branch }
		val newBranch = if (oldBranch != null && groupedNew.containsKey(oldBranch)) {
			oldBranch
		} else {
			newManga.getPreferredBranch(null)
		}
		val targetBranchChapters = groupedNew[newBranch] ?: newAllChapters

		val resolved = HistoryChapterMapper.resolveTargetChapter(
			oldChapters = oldBranchChapters,
			cachedOldChapter = cachedOldChapter,
			historyChapterId = history.chapterId,
			historyPercent = history.percent,
			historyChaptersCount = history.chaptersCount,
			newChapters = targetBranchChapters,
		)

		return HistoryEntity(
			mangaId = newManga.id,
			createdAt = history.createdAt,
			updatedAt = history.updatedAt,
			chapterId = resolved.chapter.id,
			page = history.page,
			scroll = history.scroll,
			percent = resolved.estimatedPercent,
			deletedAt = 0,
			chaptersCount = targetBranchChapters.size,
		)
	}

	internal object HistoryChapterMapper {

		private val CHAPTER_NUMBER_REGEX = Regex("""(?:ch(?:apter)?\.?|bab|ep(?:isode)?\.?)\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
		private val LEADING_NUMBER_REGEX = Regex("""\b(\d+(?:\.\d+)?)\b""")

		data class ResolvedTarget(
			val chapter: MangaChapter,
			val estimatedPercent: Float,
		)

		fun resolveTargetChapter(
			oldChapters: List<MangaChapter>,
			cachedOldChapter: MangaChapter?,
			historyChapterId: Long,
			historyPercent: Float,
			historyChaptersCount: Int,
			newChapters: List<MangaChapter>,
		): ResolvedTarget {
			require(newChapters.isNotEmpty()) { "New manga has no chapters" }
			val oldChapterFromList = oldChapters.firstOrNull { it.id == historyChapterId }
			val oldChapter = oldChapterFromList ?: cachedOldChapter
			val newIndex: Int = if (oldChapter != null) {
				val oldIdx = if (oldChapterFromList != null) {
					oldChapters.indexOfFirst { it.id == historyChapterId }.coerceAtLeast(0)
				} else if (historyChaptersCount > 0 && historyPercent in 0f..1f) {
					((historyChaptersCount - 1) * historyPercent).roundToInt().coerceAtLeast(0)
				} else {
					0
				}
				val matched = findMatchingChapter(oldChapter, oldIdx, newChapters)
				newChapters.indexOfFirst { it.id == matched.id }.coerceAtLeast(0)
			} else if (historyChaptersCount > 0 && historyPercent in 0f..1f) {
				// Old source had no cached chapters: estimate the old chapter position without overshooting
				// to the end of a longer/more complete source.
				val estimatedOldIndex = ((historyChaptersCount - 1) * historyPercent).roundToInt()
					.coerceIn(0, historyChaptersCount - 1)
				val expectedNumber = (estimatedOldIndex + 1).toFloat()
				val byNum = newChapters.indexOfFirst { it.number == expectedNumber }
				when {
					byNum >= 0 -> byNum
					estimatedOldIndex in newChapters.indices -> estimatedOldIndex
					else -> ((newChapters.lastIndex * historyPercent).roundToInt()).coerceIn(newChapters.indices)
				}
			} else if (historyPercent in 0f..1f) {
				((newChapters.lastIndex * historyPercent).roundToInt()).coerceIn(newChapters.indices)
			} else {
				0
			}

			val target = newChapters[newIndex]
			val total = newChapters.size.toFloat()
			val estimatedPercent = ((newIndex + 1f) / total).coerceIn(0f, 1f)
			return ResolvedTarget(target, estimatedPercent)
		}

		fun findMatchingChapter(
			oldChapter: MangaChapter,
			oldIndex: Int,
			newChapters: List<MangaChapter>,
		): MangaChapter {
			if (oldChapter.number > 0f) {
				newChapters.firstOrNull {
					it.volume == oldChapter.volume && it.number == oldChapter.number
				}?.let { return it }
				newChapters.firstOrNull { it.number == oldChapter.number }?.let { return it }
			}
			val titleNumber = extractChapterNumber(oldChapter.title)
			if (titleNumber != null && titleNumber > 0f) {
				newChapters.firstOrNull { it.number == titleNumber }?.let { return it }
				newChapters.firstOrNull { extractChapterNumber(it.title) == titleNumber }?.let { return it }
			}
			return newChapters.getOrNull(oldIndex) ?: newChapters.last()
		}

		private fun extractChapterNumber(title: String?): Float? {
			if (title.isNullOrBlank()) return null
			return CHAPTER_NUMBER_REGEX.find(title)?.groupValues?.get(1)?.toFloatOrNull()
				?: LEADING_NUMBER_REGEX.find(title)?.groupValues?.get(1)?.toFloatOrNull()
		}
	}
}
