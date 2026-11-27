package io.github.landwarderer.futon.alternatives.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaParserSource

class MigrateHistoryChapterMapperTest {

	private val oldSource = MangaParserSource.entries[0]
	private val newSource = MangaParserSource.entries[1]

	@Test
	fun exactChapterNumberMapsToSameChapterInLongerSource() {
		val oldChapters = (1..91).map { ch(id = it.toLong(), number = it.toFloat(), title = "Chapter $it") }
		val newChapters = (1..150).map { ch(id = 1000L + it, number = it.toFloat(), title = "Chapter $it", source = newSource) }

		val resolved = MigrateUseCase.HistoryChapterMapper.resolveTargetChapter(
			oldChapters = oldChapters,
			cachedOldChapter = null,
			historyChapterId = 91L,
			historyPercent = 1.0f,
			historyChaptersCount = 91,
			newChapters = newChapters,
		)

		assertEquals(1091L, resolved.chapter.id)
		assertEquals(91f / 150f, resolved.estimatedPercent, 0.0001f)
	}

	@Test
	fun deadSourceWithZeroCachedChaptersDoesNotJumpToEndOfMoreCompleteSource() {
		val newChapters = (1..150).map { ch(id = 2000L + it, number = it.toFloat(), title = "Chapter $it", source = newSource) }

		val resolved = MigrateUseCase.HistoryChapterMapper.resolveTargetChapter(
			oldChapters = emptyList(),
			cachedOldChapter = null,
			historyChapterId = 91L,
			historyPercent = 1.0f,
			historyChaptersCount = 91,
			newChapters = newChapters,
		)

		// Old source had 91 chapters at 100% -> estimated index 90 (Chapter 91), not index 149 (Chapter 150)
		assertEquals(2091L, resolved.chapter.id)
		assertEquals(91f / 150f, resolved.estimatedPercent, 0.0001f)
	}

	@Test
	fun cachedOldChapterWithCrossVolumeMatchesByNumber() {
		val cachedOld = ch(id = 45L, number = 45f, volume = 3, title = "Vol. 3 Ch. 45")
		val newChapters = (1..100).map { ch(id = 3000L + it, number = it.toFloat(), volume = 0, title = "Chapter $it", source = newSource) }

		val resolved = MigrateUseCase.HistoryChapterMapper.resolveTargetChapter(
			oldChapters = emptyList(),
			cachedOldChapter = cachedOld,
			historyChapterId = 45L,
			historyPercent = 0.5f,
			historyChaptersCount = 45,
			newChapters = newChapters,
		)

		assertEquals(3045L, resolved.chapter.id)
	}

	@Test
	fun chapterNumberParsedFromTitleWhenNumericFieldIsZero() {
		val cachedOld = ch(id = 89L, number = 0f, volume = 0, title = "Bab 89 - Konfrontasi")
		val newChapters = (1..120).map {
			ch(id = 4000L + it, number = 0f, volume = 0, title = "Chapter $it", source = newSource)
		}

		val resolved = MigrateUseCase.HistoryChapterMapper.resolveTargetChapter(
			oldChapters = listOf(cachedOld),
			cachedOldChapter = null,
			historyChapterId = 89L,
			historyPercent = 0.9f,
			historyChaptersCount = 90,
			newChapters = newChapters,
		)

		assertEquals(4089L, resolved.chapter.id)
	}

	private fun ch(
		id: Long,
		number: Float,
		volume: Int = 0,
		title: String? = "Chapter $number",
		source: MangaParserSource = oldSource,
	) = MangaChapter(
		id = id,
		title = title,
		number = number,
		volume = volume,
		url = "/ch/$id",
		scanlator = null,
		uploadDate = 0L,
		branch = null,
		source = source,
	)
}
