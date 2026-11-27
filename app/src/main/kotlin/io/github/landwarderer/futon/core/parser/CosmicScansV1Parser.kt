package io.github.landwarderer.futon.core.parser

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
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
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.RATING_UNKNOWN
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.generateUid
import org.koitharu.kotatsu.parsers.util.json.getStringOrNull
import org.koitharu.kotatsu.parsers.util.json.mapJSONNotNull
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.parseSafe
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.EnumSet
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Custom parser override for CosmicScans.id (`04.cosmicscans.to` + `cdncid.csmcscns.id/v1/manga`).
 * Replaces the broken HTML `<img>` assumption in `readingPage` with signed `/img/session` -> `/img/r/`
 * image URLs generated lazily in [getPageUrl].
 */
class CosmicScansV1Parser(
	context: MangaLoaderContext,
) : PagedMangaParser(context, MangaParserSource.COSMIC_SCANS, pageSize = 24) {

	override val configKeyDomain = ConfigKey.Domain("04.cosmicscans.to", "02.cosmicscans.to", "01.cosmicscans.to")

	private val apiUrl = "https://cdncid.csmcscns.id/v1/manga"

	override val sourceLocale: Locale = Locale.ENGLISH

	override fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>) {
		super.onCreateConfig(keys)
		keys.add(userAgentKey)
	}

	override val availableSortOrders: Set<SortOrder> = EnumSet.of(
		SortOrder.UPDATED,
		SortOrder.POPULARITY,
		SortOrder.NEWEST,
		SortOrder.ALPHABETICAL,
		SortOrder.ALPHABETICAL_DESC,
	)

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isSearchSupported = true,
			isSearchWithFiltersSupported = true,
			isMultipleTagsSupported = true,
			isAuthorSearchSupported = true,
		)

	override suspend fun getFilterOptions() = MangaListFilterOptions(
		availableTags = GENRES.mapTo(LinkedHashSet(GENRES.size)) { title ->
			MangaTag(key = title.lowercase(Locale.ENGLISH), title = title, source = source)
		},
	)

	private val apiHeaders
		get() = getRequestHeaders().newBuilder()
			.set("Origin", "https://$domain")
			.set("Referer", "https://$domain/")
			.build()

	private val cursors = ConcurrentHashMap<String, String>()
	private val sessionCache = ConcurrentHashMap<String, ImageSession>()
	private val sessionMutex = Mutex()

	override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
		val wantedTags = filter.tags.mapTo(HashSet(filter.tags.size)) { it.title.lowercase(Locale.ENGLISH) }
		val query = filter.query?.nullIfEmpty() ?: filter.author?.nullIfEmpty()

		if (query != null) {
			if (page > 1) return emptyList()
			val url = "$apiUrl/search".toHttpUrl().newBuilder()
				.addQueryParameter("limit", pageSize.toString())
				.addQueryParameter("q", query)
				.build()
			return webClient.httpGet(url, apiHeaders).parseJson()
				.optJSONArray("data")
				?.mapJSONNotNull { it.toManga() }
				.orEmpty()
				.filter { it.matches(wantedTags) }
		}

		val orderBy = when (order) {
			SortOrder.UPDATED -> "update"
			SortOrder.POPULARITY -> "popular"
			SortOrder.NEWEST -> "added"
			SortOrder.ALPHABETICAL -> "az"
			SortOrder.ALPHABETICAL_DESC -> "za"
			else -> "update"
		}
		var cursor = if (page > 1) cursors["$orderBy:$page"] ?: return emptyList() else null

		val result = ArrayList<Manga>(pageSize)
		var requests = 0
		while (true) {
			val url = "$apiUrl/filter".toHttpUrl().newBuilder()
				.addQueryParameter("limit", pageSize.toString())
				.addQueryParameter("order_by", orderBy)
				.apply { cursor?.let { addQueryParameter("after", it) } }
				.build()
			val response = webClient.httpGet(url, apiHeaders).parseJson()
			response.optJSONArray("data")
				?.mapJSONNotNull { it.toManga() }
				?.filterTo(result) { it.matches(wantedTags) }
			cursor = response.optJSONObject("cursor")?.getStringOrNull("nextCursor")
			requests++
			if (cursor == null || wantedTags.isEmpty() || result.size >= pageSize) break
			if (requests >= MAX_FILTERED_REQUESTS) break
		}
		cursor?.let { cursors["$orderBy:${page + 1}"] = it }
		return result
	}

	private fun Manga.matches(wantedTags: Set<String>): Boolean = wantedTags.isEmpty() ||
		wantedTags.all { wanted -> tags.any { it.title.lowercase(Locale.ENGLISH) == wanted } }

	private fun JSONObject.toManga(): Manga? {
		val slug = getStringOrNull("slug") ?: return null
		val title = getStringOrNull("title") ?: return null
		return Manga(
			id = generateUid(slug),
			url = "/series/$slug",
			publicUrl = "https://$domain/series/$slug",
			title = title,
			altTitles = emptySet(),
			coverUrl = getStringOrNull("cover"),
			largeCoverUrl = getStringOrNull("big_cover") ?: getStringOrNull("cover"),
			authors = setOfNotNull(getStringOrNull("author").realName()),
			description = getStringOrNull("sinopsis"),
			tags = optJSONArray("genres").toTags() + optJSONArray("genre").toTags(),
			state = parseState(getStringOrNull("status")),
			rating = getStringOrNull("rating")?.toFloatOrNull()?.div(10f) ?: RATING_UNKNOWN,
			contentRating = null,
			source = source,
		)
	}

	override suspend fun getDetails(manga: Manga): Manga {
		val slug = manga.url.removeSuffix("/").substringAfterLast('/')
		val data = webClient.httpGet("$apiUrl/mangaDetail/$slug", apiHeaders).parseJson()
			.optJSONObject("data")
			?: return manga

		val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
			timeZone = TimeZone.getTimeZone("UTC")
		}
		val seenSlugs = HashSet<String>()
		val chapters = data.optJSONArray("chapters")?.mapJSONNotNull { item ->
			val chapterSlug = item.getStringOrNull("slug") ?: return@mapJSONNotNull null
			if (item.getStringOrNull("redirect_link") != null) return@mapJSONNotNull null
			val numberText = item.getStringOrNull("chapterNum").orEmpty()
			val number = CHAPTER_NUMBER_REGEX.find(numberText)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
			if (!seenSlugs.add(chapterSlug)) return@mapJSONNotNull null
			MangaChapter(
				id = generateUid(chapterSlug),
				title = numberText.nullIfEmpty()?.let { "Chapter $it" },
				number = number,
				volume = 0,
				url = "/chapter/$chapterSlug",
				scanlator = null,
				uploadDate = dateFormat.parseSafe(item.getStringOrNull("time")),
				branch = null,
				source = source,
			)
		}?.sortedBy { it.number }.orEmpty()

		return manga.copy(
			title = data.getStringOrNull("title") ?: manga.title,
			coverUrl = data.getStringOrNull("cover") ?: manga.coverUrl,
			largeCoverUrl = data.getStringOrNull("big_cover")
				?: data.getStringOrNull("cover")
				?: manga.largeCoverUrl
				?: manga.coverUrl,
			description = data.getStringOrNull("sinopsis") ?: manga.description,
			authors = setOfNotNull(
				data.getStringOrNull("author").realName(),
				data.getStringOrNull("artist").realName(),
			).ifEmpty { manga.authors },
			tags = (data.optJSONArray("genre").toTags() + data.optJSONArray("genres").toTags())
				.ifEmpty { manga.tags },
			state = parseState(data.getStringOrNull("status")) ?: manga.state,
			rating = data.getStringOrNull("rating")?.toFloatOrNull()?.div(10f) ?: manga.rating,
			chapters = chapters,
		)
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
		val slug = chapter.url.removeSuffix("/").substringAfterLast('/')
		val data = webClient.httpGet("$apiUrl/readingPage/$slug", apiHeaders).parseJson()
			.optJSONObject("data")
			?: return emptyList()
		if (data.getStringOrNull("redirect_link") != null) return emptyList()

		val chaptersArr = data.optJSONArray("chapters")
		if (chaptersArr != null && chaptersArr.length() > 0) {
			val first = chaptersArr.optString(0)
			// Legacy format embedded <img> HTML fragments; current API returns /img/trap/<idx> placeholder URLs.
			if (first.contains("<img", ignoreCase = true)) {
				return (0 until chaptersArr.length()).mapNotNull { i ->
					val html = chaptersArr.optString(i).nullIfEmpty() ?: return@mapNotNull null
					val url = Jsoup.parseBodyFragment(html).selectFirst("img")?.attr("src")?.trim()?.nullIfEmpty()
						?: return@mapNotNull null
					MangaPage(id = generateUid(url), url = url, preview = null, source = source)
				}
			}
		}

		val pageCount = data.optInt("pageCount", 0).takeIf { it > 0 }
			?: chaptersArr?.length()
			?: 0
		if (pageCount <= 0) return emptyList()

		return List(pageCount) { index ->
			val tokenUrl = "$VIRTUAL_PAGE_SCHEME$slug/$index"
			MangaPage(
				id = generateUid(tokenUrl),
				url = tokenUrl,
				preview = null,
				source = source,
			)
		}
	}

	override suspend fun getPageUrl(page: MangaPage): String {
		if (!page.url.startsWith(VIRTUAL_PAGE_SCHEME)) {
			return super.getPageUrl(page)
		}
		val rest = page.url.removePrefix(VIRTUAL_PAGE_SCHEME)
		val slug = rest.substringBefore('/')
		val index = rest.substringAfter('/')
		val session = getOrCreateImageSession(slug)
		return CosmicScansSignedUrl.buildImageUrl(apiUrl, session, slug, index, System.currentTimeMillis())
	}

	private suspend fun getOrCreateImageSession(slug: String): ImageSession {
		val now = System.currentTimeMillis()
		sessionCache[slug]?.takeIf { now - it.createdAtMs < SESSION_TTL_MS }?.let { return it }
		return sessionMutex.withLock {
			val checkNow = System.currentTimeMillis()
			sessionCache[slug]?.takeIf { checkNow - it.createdAtMs < SESSION_TTL_MS }?.let { return@withLock it }
			val headers = apiHeaders.newBuilder()
				.set("Content-Type", "application/json")
				.build()
			val body = JSONObject().put("chapter_slug", slug)
			val json = webClient.httpPost("$apiUrl/img/session".toHttpUrl(), body, headers).parseJson()
			val data = json.getJSONObject("data")
			val axis = data.getJSONArray("axisKeys")
			val session = ImageSession(
				sessionId = data.getString("sessionId"),
				signKey = CosmicScansSignedUrl.decodeHex(axis.getString(0)),
				maskKey = CosmicScansSignedUrl.decodeHex(axis.getString(1)),
				createdAtMs = System.currentTimeMillis(),
			)
			sessionCache[slug] = session
			session
		}
	}

	private fun JSONArray?.toTags(): Set<MangaTag> {
		if (this == null) return emptySet()
		return (0 until length()).mapNotNullTo(LinkedHashSet()) { i ->
			val title = optString(i).trim().nullIfEmpty() ?: return@mapNotNullTo null
			MangaTag(key = title.lowercase(Locale.ENGLISH), title = title, source = source)
		}
	}

	private fun String?.realName(): String? = this?.trim()
		?.takeIf { it.isNotEmpty() && it.lowercase(Locale.ENGLISH) !in CREATOR_PLACEHOLDERS }

	private fun parseState(value: String?): MangaState? = when (value?.lowercase(Locale.ENGLISH)) {
		"ongoing" -> MangaState.ONGOING
		"completed", "complete" -> MangaState.FINISHED
		"hiatus", "on hiatus", "on-hold", "on hold" -> MangaState.PAUSED
		"dropped", "cancelled", "canceled" -> MangaState.ABANDONED
		else -> null
	}

	internal data class ImageSession(
		val sessionId: String,
		val signKey: ByteArray,
		val maskKey: ByteArray,
		val createdAtMs: Long,
	)

	internal object CosmicScansSignedUrl {
		fun decodeHex(hex: String): ByteArray {
			val len = hex.length
			val out = ByteArray(len / 2)
			var i = 0
			while (i < len) {
				out[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
				i += 2
			}
			return out
		}

		fun buildImageUrl(
			apiUrl: String,
			session: ImageSession,
			slug: String,
			index: String,
			epochMillis: Long,
		): String {
			val plain = "$slug:$index:$epochMillis".toByteArray(Charsets.UTF_8)
			val masked = ByteArray(plain.size) { i ->
				(plain[i].toInt() xor session.maskKey[i % session.maskKey.size].toInt()).toByte()
			}
			val mac = Mac.getInstance("HmacSHA256").apply {
				init(SecretKeySpec(session.signKey, "HmacSHA256"))
			}
			val sig = mac.doFinal(masked)
			val encoder = Base64.getUrlEncoder().withoutPadding()
			return "$apiUrl/img/r/${session.sessionId}.${encoder.encodeToString(sig)}.${encoder.encodeToString(masked)}"
		}
	}

	private companion object {
		private const val MAX_FILTERED_REQUESTS = 5
		private const val SESSION_TTL_MS = 4 * 60 * 1000L
		private const val VIRTUAL_PAGE_SCHEME = "cosmic-page://"
		private val CHAPTER_NUMBER_REGEX = Regex("""^\s*(\d+(?:\.\d+)?)""")
		private val CREATOR_PLACEHOLDERS = setOf("-", "--", "?", "n/a", "na", "unknown", "null")
		private val GENRES = listOf(
			"Action", "Adventure", "Comedy", "Drama", "Ecchi", "Fantasy", "Harem",
			"Historical", "Horror", "Isekai", "Josei", "Magic", "Martial Arts",
			"Mature", "Murim", "Mystery", "Psychological", "Regression",
			"Reincarnation", "Romance", "School Life", "Sci-fi", "Seinen",
			"Shoujo", "Shounen", "Slice of Life", "Sports", "Super Power",
			"Supernatural", "Survival", "System", "Thriller", "Tragedy",
		)
	}
}
