package io.github.landwarderer.futon.core.parser

import okhttp3.Headers
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaParserSource
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.RATING_UNKNOWN
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.generateUid
import org.koitharu.kotatsu.parsers.util.oneOrThrowIfMany
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.parseSafe
import org.koitharu.kotatsu.parsers.util.urlEncoded
import java.text.SimpleDateFormat
import java.util.EnumSet
import java.util.Locale

/**
 * Custom parser override for Ryukomik (`ryukomik.com` + `api.ryukomik.com/komiku`), replacing
 * the dead `ryukomik.my.id` / `api.ryukomik.web.id` hosts in the bundled parser.
 */
class RyukomikV2Parser(
	context: MangaLoaderContext,
) : PagedMangaParser(context, MangaParserSource.RYUKOMIK, 50) {

	override val configKeyDomain = ConfigKey.Domain("ryukomik.com")

	private val apiBase: String
		get() = "https://api.$domain/komiku"

	private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.ROOT)

	override fun getRequestHeaders(): Headers = super.getRequestHeaders().newBuilder()
		.set("Referer", "https://$domain/")
		.build()

	override val availableSortOrders: Set<SortOrder> = EnumSet.of(
		SortOrder.ALPHABETICAL,
		SortOrder.UPDATED,
	)

	override val defaultSortOrder: SortOrder
		get() = SortOrder.ALPHABETICAL

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isSearchSupported = true,
			isSearchWithFiltersSupported = false,
		)

	override suspend fun getFilterOptions() = MangaListFilterOptions(
		availableContentTypes = EnumSet.of(
			ContentType.MANGA,
			ContentType.MANHWA,
			ContentType.MANHUA,
		),
	)

	override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
		val query = filter.query
		val type = filter.types.oneOrThrowIfMany()
		val json: JSONObject = when {
			!query.isNullOrEmpty() -> {
				if (page > 1) return emptyList()
				webClient.httpGet("$apiBase/search?q=${query.urlEncoded()}", getRequestHeaders()).parseJson()
			}

			order == SortOrder.UPDATED && type == null -> {
				if (page > 1) return emptyList()
				webClient.httpGet("$apiBase/terbaru", getRequestHeaders()).parseJson()
			}

			else -> {
				val url = buildString {
					append(apiBase).append("/list?page=").append(page)
					when (type) {
						ContentType.MANGA -> append("&tipe=manga")
						ContentType.MANHWA -> append("&tipe=manhwa")
						ContentType.MANHUA -> append("&tipe=manhua")
						else -> Unit
					}
				}
				webClient.httpGet(url, getRequestHeaders()).parseJson()
			}
		}
		val data = json.optJSONArray("data") ?: return emptyList()
		return (0 until data.length()).mapNotNull { i -> parseManga(data.getJSONObject(i)) }
	}

	private fun parseManga(obj: JSONObject): Manga? {
		val slug = obj.optString("slug").ifBlank {
			val link = obj.optString("detail_link").ifBlank { obj.optString("link") }
			link.trimEnd('/').substringAfterLast('/')
		}
		if (slug.isBlank()) return null
		val title = obj.optString("title").trim()
		if (title.isBlank()) return null
		val url = "/manga/$slug"
		return Manga(
			id = generateUid(url),
			title = title,
			altTitles = emptySet(),
			url = url,
			publicUrl = "https://$domain/komik/komiku/$slug",
			rating = RATING_UNKNOWN,
			contentRating = ContentRating.SAFE,
			coverUrl = obj.optString("image").ifBlank { null },
			tags = emptySet(),
			state = parseState(obj.optString("status")),
			authors = emptySet(),
			source = source,
		)
	}

	override suspend fun getDetails(manga: Manga): Manga {
		val slug = manga.url.trimEnd('/').substringAfterLast('/')
		val json = webClient.httpGet("$apiBase/detail/$slug", getRequestHeaders()).parseJson()
		if (!json.optBoolean("success", false)) return manga
		val data = json.optJSONObject("data") ?: return manga

		val authors = data.optString("Pengarang")
			.split(',')
			.map { it.trim() }
			.filter { it.isNotEmpty() && it != "-" }
			.toSet()

		val tags = LinkedHashSet<MangaTag>()
		val genresArr = data.optJSONArray("genres")
		if (genresArr != null) {
			for (i in 0 until genresArr.length()) {
				val g = genresArr.optString(i).trim()
				if (g.isNotEmpty()) tags.add(MangaTag(title = g, key = g.lowercase(Locale.ROOT), source = source))
			}
		} else {
			data.optString("genres").split(',').forEach { raw ->
				val g = raw.trim()
				if (g.isNotEmpty()) tags.add(MangaTag(title = g, key = g.lowercase(Locale.ROOT), source = source))
			}
		}

		val title = data.optString("title").trim()
			.removePrefix("Komik ")
			.trim()
			.ifBlank { manga.title }

		return manga.copy(
			title = title,
			description = data.optString("synopsis").trim().ifBlank { null },
			state = parseState(data.optString("status")),
			authors = authors,
			tags = tags,
			coverUrl = data.optString("thumbnail").ifBlank { manga.coverUrl },
			chapters = parseChapterList(data.optJSONArray("chapters")),
		)
	}

	private fun parseChapterList(arr: JSONArray?): List<MangaChapter> {
		if (arr == null) return emptyList()
		return (0 until arr.length()).mapNotNull { i ->
			val obj = arr.getJSONObject(i)
			val slug = obj.optString("slug").ifBlank {
				obj.optString("link").trimEnd('/').substringAfterLast('/')
			}
			if (slug.isBlank()) return@mapNotNull null
			val title = obj.optString("title").trim()
			val number = CHAPTER_NUM_REGEX.find(title.ifBlank { slug })?.value?.toFloatOrNull() ?: 0f
			MangaChapter(
				id = generateUid(slug),
				title = title.ifBlank { null },
				number = number,
				volume = 0,
				url = "/chapter/$slug",
				scanlator = null,
				uploadDate = dateFormat.parseSafe(obj.optString("date")),
				branch = null,
				source = source,
			)
		}.sortedBy { it.number }
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
		val slug = chapter.url.trimEnd('/').substringAfterLast('/')
		val json = webClient.httpGet("$apiBase/chapter/$slug", getRequestHeaders()).parseJson()
		if (!json.optBoolean("success", false)) return emptyList()
		val images = json.optJSONArray("images") ?: return emptyList()
		return (0 until images.length()).mapNotNull { i ->
			val url = images.optString(i)
			if (url.isBlank()) return@mapNotNull null
			MangaPage(
				id = generateUid("${chapter.url}#$i"),
				url = url,
				preview = null,
				source = source,
			)
		}
	}

	private fun parseState(text: String): MangaState? = when {
		text.contains("ongoing", ignoreCase = true) -> MangaState.ONGOING
		text.contains("completed", ignoreCase = true) ||
			text.contains("tamat", ignoreCase = true) ||
			text.contains("end", ignoreCase = true) -> MangaState.FINISHED
		text.contains("hiatus", ignoreCase = true) -> MangaState.PAUSED
		else -> null
	}

	private companion object {
		private val CHAPTER_NUM_REGEX = Regex("""(\d+(?:\.\d+)?)""")
	}
}
