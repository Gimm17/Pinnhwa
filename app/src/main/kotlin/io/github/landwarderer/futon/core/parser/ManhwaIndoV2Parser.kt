package io.github.landwarderer.futon.core.parser

import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaParserSource
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.RATING_UNKNOWN
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.attrAsAbsoluteUrlOrNull
import org.koitharu.kotatsu.parsers.util.attrAsRelativeUrlOrNull
import org.koitharu.kotatsu.parsers.util.generateUid
import org.koitharu.kotatsu.parsers.util.parseHtml
import org.koitharu.kotatsu.parsers.util.src
import org.koitharu.kotatsu.parsers.util.toAbsoluteUrl
import org.koitharu.kotatsu.parsers.util.urlEncoded
import java.util.EnumSet

/**
 * Custom parser override for ManhwaIndo (`www.manhwaindo.my`) after its migration to the `bm-card` theme.
 */
class ManhwaIndoV2Parser(
	context: MangaLoaderContext,
) : PagedMangaParser(context, MangaParserSource.MANHWAINDO, pageSize = 12) {

	override val configKeyDomain = ConfigKey.Domain("www.manhwaindo.my")

	override val availableSortOrders: Set<SortOrder> = EnumSet.of(SortOrder.UPDATED)

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isSearchSupported = true,
			isSearchWithFiltersSupported = false,
		)

	override fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>) {
		super.onCreateConfig(keys)
		keys.add(userAgentKey)
	}

	override suspend fun getFilterOptions() = MangaListFilterOptions()

	override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
		val query = filter.query?.trim().orEmpty()
		val url = if (query.isNotEmpty()) {
			if (page <= 1) {
				"https://$domain/?s=${query.urlEncoded()}"
			} else {
				"https://$domain/page/$page/?s=${query.urlEncoded()}"
			}
		} else {
			if (page <= 1) {
				"https://$domain/series/"
			} else {
				"https://$domain/series/page/$page/"
			}
		}

		val doc = webClient.httpGet(url, getRequestHeaders()).parseHtml()
		return doc.select("li.bm-card-wrap a.bm-card").mapNotNull { card ->
			val href = card.attrAsRelativeUrlOrNull("href") ?: return@mapNotNull null
			val title = card.selectFirst(".bm-card__title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
				?: return@mapNotNull null
			val cover = card.selectFirst("img")?.attrAsAbsoluteUrlOrNull("src")
			Manga(
				id = generateUid(href),
				url = href,
				publicUrl = href.toAbsoluteUrl(domain),
				title = title,
				altTitles = emptySet(),
				coverUrl = cover,
				rating = RATING_UNKNOWN,
				contentRating = null,
				tags = emptySet(),
				state = null,
				authors = emptySet(),
				source = source,
			)
		}
	}

	override suspend fun getDetails(manga: Manga): Manga {
		val doc = webClient.httpGet(manga.url.toAbsoluteUrl(domain), getRequestHeaders()).parseHtml()
		val title = doc.selectFirst("h1.bm-series__title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
			?: manga.title
		val altTitles = doc.selectFirst("p.bm-series__alt")?.text()
			?.split(',')
			?.mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }
			?.toSet()
			.orEmpty()
		val statusText = doc.selectFirst(".bm-badge--status")?.text()?.trim()?.lowercase()
		val state = when {
			statusText == null -> manga.state
			"ongoing" in statusText -> MangaState.ONGOING
			"completed" in statusText || "tamat" in statusText -> MangaState.FINISHED
			"hiatus" in statusText -> MangaState.PAUSED
			else -> manga.state
		}
		val description = doc.selectFirst(".bm-synopsis__body")?.text()?.trim()?.takeIf { it.isNotEmpty() }
			?: manga.description
		val coverUrl = doc.selectFirst(".bm-series__cover img")?.attrAsAbsoluteUrlOrNull("src")
			?: manga.coverUrl

		val rawItems = doc.select("ul.bm-chlist a.bm-chitem")
		val total = rawItems.size
		val chapters = rawItems.mapIndexedNotNull { idx, a ->
			val href = a.attrAsRelativeUrlOrNull("href") ?: return@mapIndexedNotNull null
			val name = a.selectFirst(".bm-chitem__name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
			val number = name?.let { CHAPTER_NUM_REGEX.find(it)?.groupValues?.get(1)?.toFloatOrNull() }
				?: (total - idx).toFloat()
			MangaChapter(
				id = generateUid(href),
				title = name,
				number = number,
				volume = 0,
				url = href,
				scanlator = null,
				uploadDate = 0L,
				branch = null,
				source = source,
			)
		}.reversed()

		return manga.copy(
			title = title,
			altTitles = altTitles,
			state = state,
			description = description,
			coverUrl = coverUrl,
			chapters = chapters,
		)
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
		val doc = webClient.httpGet(chapter.url.toAbsoluteUrl(domain), getRequestHeaders()).parseHtml()
		val images = doc.select("div.reader-area img")
		val seen = HashSet<String>()
		return images.mapNotNull { img ->
			val alt = img.attr("alt")
			if (alt.contains("iklan", ignoreCase = true)) return@mapNotNull null
			val url = img.src()?.takeIf { it.isNotBlank() }?.toAbsoluteUrl(domain) ?: return@mapNotNull null
			val lower = url.lowercase()
			if (lower.endsWith(".gif") || lower.contains("thumbnail") || lower.contains("cropped-")) {
				return@mapNotNull null
			}
			if (!seen.add(url)) return@mapNotNull null
			MangaPage(
				id = generateUid(url),
				url = url,
				preview = null,
				source = source,
			)
		}
	}

	private companion object {
		private val CHAPTER_NUM_REGEX = Regex("""(\d+(?:\.\d+)?)""")
	}
}
