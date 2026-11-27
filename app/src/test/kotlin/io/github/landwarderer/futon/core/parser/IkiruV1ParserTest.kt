package io.github.landwarderer.futon.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaState

class IkiruV1ParserTest {

	@Test
	fun testExtractSlugSupportsLegacyAndNewFormats() {
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("/manga/martabat-sang-chaebol"))
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("/series/martabat-sang-chaebol/"))
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("https://v1.ikiru.wtf/series/martabat-sang-chaebol"))
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("https://11.ikiru.wtf/manga/martabat-sang-chaebol?ref=1"))
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("""{"slug":"martabat-sang-chaebol"}"""))
		assertEquals("martabat-sang-chaebol", IkiruV1Codec.extractSlug("martabat-sang-chaebol"))
	}

	@Test
	fun testExtractChapterKeySupportsLegacyAndNewUrls() {
		assertEquals(
			"martabat-sang-chaebol" to "12.5",
			IkiruV1Codec.extractChapterKey("/manga/martabat-sang-chaebol/chapter-12.5"),
		)
		assertEquals(
			"martabat-sang-chaebol" to "42",
			IkiruV1Codec.extractChapterKey("https://v1.ikiru.wtf/series/martabat-sang-chaebol/chapter/42/"),
		)
		assertNull(IkiruV1Codec.extractChapterKey("/manga/martabat-sang-chaebol/chapter-12-5"))
	}

	@Test
	fun testParseSeriesListDetailChaptersAndPages() {
		val listJson = """
			{
			  "success": true,
			  "data": [
			    {"title": "Martabat Sang Chaebol", "slug": "martabat-sang-chaebol", "coverUrl": "https://cdn.ikiru.wtf/c.webp", "rating": 7.7}
			  ],
			  "pagination": {"hasNextPage": true}
			}
		""".trimIndent()
		val items = IkiruV1Codec.parseSeriesList(listJson)
		assertEquals(1, items.size)
		assertEquals("Martabat Sang Chaebol", items[0].title)
		assertEquals("martabat-sang-chaebol", items[0].slug)
		assertEquals(0.77f, items[0].normalizedRating(), 0.001f)

		val detailJson = """
			{
			  "success": true,
			  "data": {
			    "title": "Martabat Sang Chaebol",
			    "slug": "martabat-sang-chaebol",
			    "altTitles": ["Martabat Sang Chaebol", "Chaebol's Dignity"],
			    "status": "Ongoing",
			    "synopsis": "<p>Kisah <b>pewaris</b> chaebol.</p>",
			    "coverUrl": "https://cdn.ikiru.wtf/c.webp",
			    "author": "Author A",
			    "genreNames": ["Action", "Drama"],
			    "chapters": [
			      {"chapterNumber": 2.0, "title": "Martabat Sang Chaebol Chapter 2: Awal", "publishedAt": "2026-11-26T05:00:00Z"},
			      {"chapterNumber": 1.0, "title": "chapter 1", "publishedAt": "2026-11-25T05:00:00Z"}
			    ]
			  }
			}
		""".trimIndent()
		val detail = IkiruV1Codec.parseSeriesDetail(detailJson)
		assertEquals(MangaState.ONGOING, IkiruV1Codec.parseState(detail.status))
		assertEquals(2, detail.chapters.size)
		assertEquals("Chapter 2: Awal", IkiruV1Codec.cleanChapterTitle(detail.chapters[0].title, "2"))
		assertEquals("Chapter 1", IkiruV1Codec.cleanChapterTitle(detail.chapters[1].title, "1"))
		assertEquals(
			java.time.Instant.parse("2026-11-26T05:00:00Z").toEpochMilli(),
			IkiruV1Codec.parseIsoTimestamp("2026-11-26T05:00:00Z"),
		)

		val pagesJson = """
			{
			  "success": true,
			  "data": {
			    "pages": [
			      {"pageNumber": 2, "imageUrl": "https://cdn.ikiru.wtf/2.webp"},
			      {"pageNumber": 1, "imageUrl": "https://cdn.ikiru.wtf/1.webp"}
			    ]
			  }
			}
		""".trimIndent()
		val pages = IkiruV1Codec.parseChapterPages(pagesJson).sortedBy { it.pageNumber }
		assertEquals(listOf("https://cdn.ikiru.wtf/1.webp", "https://cdn.ikiru.wtf/2.webp"), pages.map { it.imageUrl })
	}
}
