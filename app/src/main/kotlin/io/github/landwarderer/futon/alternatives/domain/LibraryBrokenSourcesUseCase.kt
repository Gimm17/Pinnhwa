package io.github.landwarderer.futon.alternatives.domain

import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.model.UnknownMangaSource
import io.github.landwarderer.futon.core.model.isLocal
import io.github.landwarderer.futon.core.parser.MangaRepository
import io.github.landwarderer.futon.explore.data.MangaSourcesRepository
import io.github.landwarderer.futon.favourites.domain.FavouritesRepository
import io.github.landwarderer.futon.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaParserSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.net.ssl.SSLException

private const val SCAN_PARALLELISM = 6
private const val SCAN_ITEM_TIMEOUT_MS = 12_000L

/**
 * Scans the user's Library (Favorites) to detect titles whose source is missing, disabled, broken,
 * or returning errors (`404`, `521`, dead host, SSL failure, empty chapters), while attaching any
 * preserved reading history summary.
 */
class LibraryBrokenSourcesUseCase @Inject constructor(
	private val favouritesRepository: FavouritesRepository,
	private val sourcesRepository: MangaSourcesRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val database: MangaDatabase,
) {

	enum class BrokenReason {
		SOURCE_MISSING,
		SOURCE_BROKEN,
		SOURCE_DISABLED,
		SOURCE_DOWN,
		TITLE_NOT_FOUND,
		NO_CHAPTERS,
		LOAD_FAILED,
	}

	data class BrokenLibraryItem(
		val manga: Manga,
		val reason: BrokenReason,
		val historyChaptersCount: Int,
		val historyPercent: Float,
	)

	sealed interface ScanEvent {
		data class Progress(
			val scanned: Int,
			val total: Int,
			val brokenFound: Int,
		) : ScanEvent

		data class Completed(
			val items: List<BrokenLibraryItem>,
			val totalScanned: Int,
		) : ScanEvent
	}

	fun scanFavourites(categoryId: Long = NO_ID): Flow<ScanEvent> = channelFlow {
		val allManga = if (categoryId == NO_ID) {
			favouritesRepository.getAllManga()
		} else {
			favouritesRepository.getManga(categoryId)
		}.filterNot { it.isLocal }
			.distinctBy(Manga::id)

		val total = allManga.size
		if (total == 0) {
			send(ScanEvent.Completed(emptyList(), 0))
			return@channelFlow
		}

		val enabledSourceNames = sourcesRepository.getEnabledSources().mapTo(HashSet()) { it.name }
		val deadSourcesCache = ConcurrentHashMap<String, BrokenReason>()
		val semaphore = Semaphore(SCAN_PARALLELISM)
		val scannedCount = AtomicInteger(0)
		val brokenCount = AtomicInteger(0)

		send(ScanEvent.Progress(0, total, 0))

		val brokenItems = coroutineScope {
			allManga.map { manga ->
				async {
					val result = semaphore.withPermit {
						checkItem(manga, enabledSourceNames, deadSourcesCache)
					}
					val done = scannedCount.incrementAndGet()
					val brokenNow = if (result != null) brokenCount.incrementAndGet() else brokenCount.get()
					send(ScanEvent.Progress(done, total, brokenNow))
					result
				}
			}.awaitAll().filterNotNull()
		}

		send(ScanEvent.Completed(brokenItems, total))
	}

	private suspend fun checkItem(
		manga: Manga,
		enabledSourceNames: Set<String>,
		deadSourcesCache: ConcurrentHashMap<String, BrokenReason>,
	): BrokenLibraryItem? {
		val source = manga.source
		val staticReason: BrokenReason? = when {
			source is UnknownMangaSource -> BrokenReason.SOURCE_MISSING
			(source as? MangaParserSource)?.isBroken == true -> BrokenReason.SOURCE_BROKEN
			source.name !in enabledSourceNames -> BrokenReason.SOURCE_DISABLED
			else -> deadSourcesCache[source.name]
		}
		if (staticReason != null) {
			return toBrokenItem(manga, staticReason)
		}

		val detailsResult = withTimeoutOrNull(SCAN_ITEM_TIMEOUT_MS) {
			runCatchingCancellable {
				mangaRepositoryFactory.create(source).getDetails(manga)
			}
		}

		val reason: BrokenReason? = when {
			detailsResult == null -> BrokenReason.SOURCE_DOWN
			detailsResult.isSuccess -> {
				val details = detailsResult.getOrNull()
				if (details?.chapters.isNullOrEmpty()) BrokenReason.NO_CHAPTERS else null
			}

			else -> {
				val err = detailsResult.exceptionOrNull()
				when (err) {
					is NotFoundException -> BrokenReason.TITLE_NOT_FOUND
					is UnknownHostException,
					is SSLException,
					is InterruptedIOException,
					-> {
						deadSourcesCache.putIfAbsent(source.name, BrokenReason.SOURCE_DOWN)
						BrokenReason.SOURCE_DOWN
					}

					else -> {
						val msg = err?.message.orEmpty()
						if (msg.contains("521") || msg.contains("522") || msg.contains("523") || msg.contains("525")) {
							deadSourcesCache.putIfAbsent(source.name, BrokenReason.SOURCE_DOWN)
							BrokenReason.SOURCE_DOWN
						} else {
							BrokenReason.LOAD_FAILED
						}
					}
				}
			}
		}

		return reason?.let { toBrokenItem(manga, it) }
	}

	private suspend fun toBrokenItem(manga: Manga, reason: BrokenReason): BrokenLibraryItem {
		val history = database.getHistoryDao().find(manga.id)
		return BrokenLibraryItem(
			manga = manga,
			reason = reason,
			historyChaptersCount = history?.chaptersCount ?: 0,
			historyPercent = history?.percent ?: -1f,
		)
	}
}
