package io.github.landwarderer.futon.core.parser

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.exception.ParseException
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
import org.koitharu.kotatsu.parsers.util.parseRaw
import org.koitharu.kotatsu.parsers.util.urlBuilder
import java.time.Instant
import java.util.EnumSet
import java.util.Locale

/**
 * Custom parser override for Ikiru's redesigned API (`/api/v1/series`, `/api/v1/genres`) on `v1.ikiru.wtf`.
 * Preserves legacy `/manga/<slug>` and `/manga/<slug>/chapter-<n>` keys so existing favorites and
 * reading history stay matched seamlessly.
 */
class IkiruV1Parser(
	context: MangaLoaderContext,
) : PagedMangaParser(context, MangaParserSource.IKIRU, pageSize = 20) {

	override val configKeyDomain = ConfigKey.Domain("v1.ikiru.wtf")

	override val availableSortOrders: Set<SortOrder> = EnumSet.of(
		SortOrder.POPULARITY,
		SortOrder.UPDATED,
		SortOrder.ADDED,
		SortOrder.RATING,
		SortOrder.ALPHABETICAL,
	)

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isMultipleTagsSupported = true,
			isTagsExclusionSupported = true,
			isSearchSupported = true,
			isSearchWithFiltersSupported = true,
		)

	override fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>) {
		super.onCreateConfig(keys)
		keys.add(userAgentKey)
	}

	override fun getRequestHeaders(): Headers = super.getRequestHeaders().newBuilder()
		.set("Accept", "application/json, text/plain, */*")
		.set("Referer", "https://$domain/")
		.set("Origin", "https://$domain")
		.build()

	override suspend fun getFilterOptions(): MangaListFilterOptions {
		val url = urlBuilder()
			.addPathSegments("api/v1/genres")
			.build()
		val raw = webClient.httpGet(url).parseRaw()
		val genres = IkiruV1Codec.parseGenres(raw)
		val tags = genres.mapTo(LinkedHashSet(genres.size)) { genre ->
			MangaTag(
				title = genre.name,
				key = genre.slug,
				source = source,
			)
		}
		return MangaListFilterOptions(
			availableTags = tags,
			availableStates = EnumSet.of(MangaState.ONGOING, MangaState.FINISHED),
			availableContentTypes = EnumSet.of(
				ContentType.MANHWA,
				ContentType.MANGA,
				ContentType.MANHUA,
				ContentType.NOVEL,
			),
		)
	}

	override suspend fun getListPage(
		page: Int,
		order: SortOrder,
		filter: MangaListFilter,
	): List<Manga> {
		val builder = urlBuilder()
			.addPathSegments("api/v1/series")
			.addQueryParameter("page", page.toString())
			.addQueryParameter(
				"sort",
				when (order) {
					SortOrder.POPULARITY -> "popular"
					SortOrder.UPDATED -> "update"
					SortOrder.ADDED -> "added"
					SortOrder.RATING -> "rating"
					SortOrder.ALPHABETICAL -> "title"
					else -> "popular"
				},
			)

		filter.query?.trim()?.takeIf { it.isNotEmpty() }?.let { query ->
			builder.addQueryParameter("q", query)
		}

		if (filter.tags.isNotEmpty()) {
			builder.addQueryParameter("genre", filter.tags.joinToString(",") { it.key })
		}

		if (filter.tagsExclude.isNotEmpty()) {
			builder.addQueryParameter("exclude", filter.tagsExclude.joinToString(",") { it.key })
		}

		filter.states.oneOrThrowIfMany()?.let { state ->
			val param = when (state) {
				MangaState.ONGOING -> "Ongoing"
				MangaState.FINISHED -> "Completed"
				else -> null
			}
			if (param != null) {
				builder.addQueryParameter("status", param)
			}
		}

		filter.types.oneOrThrowIfMany()?.let { type ->
			val param = when (type) {
				ContentType.MANHWA -> "Manhwa"
				ContentType.MANGA -> "Manga"
				ContentType.MANHUA -> "Manhua"
				ContentType.NOVEL -> "Novel"
				else -> null
			}
			if (param != null) {
				builder.addQueryParameter("type", param)
			}
		}

		val raw = webClient.httpGet(builder.build()).parseRaw()
		val items = IkiruV1Codec.parseSeriesList(raw)
		return items.map { item ->
			val relativeUrl = "/manga/${item.slug}"
			Manga(
				id = generateUid(relativeUrl),
				title = item.title,
				altTitles = emptySet(),
				url = relativeUrl,
				publicUrl = "https://$domain/series/${item.slug}",
				rating = item.normalizedRating(),
				contentRating = null,
				coverUrl = item.coverUrl,
				tags = emptySet(),
				state = IkiruV1Codec.parseState(item.status),
				authors = emptySet(),
				source = source,
			)
		}
	}

	override suspend fun getDetails(manga: Manga): Manga {
		val slug = IkiruV1Codec.extractSlug(manga.url)
		val url = urlBuilder()
			.addPathSegments("api/v1/series")
			.addPathSegment(slug)
			.build()
		val raw = webClient.httpGet(url).parseRaw()
		val detail = IkiruV1Codec.parseSeriesDetail(raw)

		val altTitles = detail.altTitles
			.map { it.trim() }
			.filter { it.isNotEmpty() && !it.equals(detail.title, ignoreCase = true) }
			.toSet()

		val authors = buildSet {
			detail.author?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
			detail.artist?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
		}

		val tags = detail.genreNames
			.mapNotNull { name ->
				val trimmed = name.trim()
				if (trimmed.isEmpty()) {
					null
				} else {
					MangaTag(
						title = trimmed,
						key = trimmed.lowercase(Locale.ROOT).replace(' ', '-'),
						source = source,
					)
				}
			}
			.toSet()

		val chapters = detail.chapters
			.sortedBy { it.chapterNumber }
			.map { chapter ->
				val numberStr = IkiruV1Codec.formatChapterNumber(chapter.chapterNumber)
				val chapterUrl = "/manga/$slug/chapter-$numberStr"
				MangaChapter(
					id = generateUid(chapterUrl),
					title = IkiruV1Codec.cleanChapterTitle(chapter.title, numberStr),
					number = chapter.chapterNumber,
					volume = 0,
					url = chapterUrl,
					scanlator = null,
					uploadDate = IkiruV1Codec.parseIsoTimestamp(chapter.publishedAt),
					branch = null,
					source = source,
				)
			}

		val cleanDescription = detail.synopsis
			?.let { Jsoup.parseBodyFragment(it, "https://$domain/").body().text() }
			?.trim()
			?.takeIf { it.isNotEmpty() }

		return manga.copy(
			title = detail.title.ifBlank { manga.title },
			altTitles = altTitles,
			publicUrl = "https://$domain/series/$slug",
			rating = detail.normalizedRating().takeIf { it != RATING_UNKNOWN } ?: manga.rating,
			coverUrl = detail.coverUrl ?: manga.coverUrl,
			tags = tags,
			state = IkiruV1Codec.parseState(detail.status),
			authors = authors,
			description = cleanDescription,
			chapters = chapters,
		)
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
		val (slug, number) = IkiruV1Codec.extractChapterKey(chapter.url)
			?: throw ParseException("Unsupported Ikiru chapter URL: ${chapter.url}", chapter.url)
		val url = urlBuilder()
			.addPathSegments("api/v1/series")
			.addPathSegment(slug)
			.addPathSegment("chapters")
			.addPathSegment(number)
			.build()
		val raw = webClient.httpGet(url).parseRaw()
		val pages = IkiruV1Codec.parseChapterPages(raw)
		return pages
			.sortedBy { it.pageNumber }
			.map { page ->
				MangaPage(
					id = generateUid("${chapter.url}#${page.pageNumber}:${page.imageUrl}"),
					url = page.imageUrl,
					preview = null,
					source = source,
				)
			}
	}
}

internal object IkiruV1Codec {

	private val json = Json {
		ignoreUnknownKeys = true
		coerceInputValues = true
	}

	private val legacyChapterRegex = Regex("""/(?:manga|series)/([^/]+)/chapter[-/]([\d.]+)/?$""")
	private val chapterTitleRegex = Regex("""(Chapter\s*[\d.]+(?:\s*[:\-].*)?)""", RegexOption.IGNORE_CASE)

	@Serializable
	data class ResponseEnvelope<T>(
		val success: Boolean = false,
		val message: String? = null,
		val data: T? = null,
		val pagination: PaginationDto? = null,
	) {
		fun requireData(): T {
			if (!success || data == null) {
				throw IllegalStateException(message ?: "Ikiru API request failed")
			}
			return data
		}
	}

	@Serializable
	data class PaginationDto(
		val hasNextPage: Boolean = false,
	)

	@Serializable
	data class SeriesItemDto(
		val title: String = "",
		val slug: String = "",
		val coverUrl: String? = null,
		val status: String? = null,
		val rating: Float? = null,
		val score: Float? = null,
	) {
		fun normalizedRating(): Float = normalizeRating(rating ?: score)
	}

	@Serializable
	data class SeriesDetailDto(
		val title: String = "",
		val slug: String = "",
		val altTitles: List<String> = emptyList(),
		val status: String? = null,
		val synopsis: String? = null,
		val coverUrl: String? = null,
		val author: String? = null,
		val artist: String? = null,
		val rating: Float? = null,
		val score: Float? = null,
		val genreNames: List<String> = emptyList(),
		val chapters: List<ChapterItemDto> = emptyList(),
	) {
		fun normalizedRating(): Float = normalizeRating(rating ?: score)
	}

	@Serializable
	data class ChapterItemDto(
		val chapterNumber: Float = 0f,
		val title: String? = null,
		val publishedAt: String? = null,
	)

	@Serializable
	data class ChapterPagesDto(
		val pages: List<PageDto> = emptyList(),
	)

	@Serializable
	data class PageDto(
		val pageNumber: Int = 0,
		val imageUrl: String = "",
	)

	@Serializable
	data class GenreDto(
		val name: String = "",
		val slug: String = "",
	)

	@Serializable
	private data class LegacyMangaUrlDto(
		val slug: String = "",
	)

	fun parseGenres(raw: String): List<GenreDto> {
		return json.decodeFromString<ResponseEnvelope<List<GenreDto>>>(raw).requireData()
	}

	fun parseSeriesList(raw: String): List<SeriesItemDto> {
		return json.decodeFromString<ResponseEnvelope<List<SeriesItemDto>>>(raw).requireData()
	}

	fun parseSeriesDetail(raw: String): SeriesDetailDto {
		return json.decodeFromString<ResponseEnvelope<SeriesDetailDto>>(raw).requireData()
	}

	fun parseChapterPages(raw: String): List<PageDto> {
		return json.decodeFromString<ResponseEnvelope<ChapterPagesDto>>(raw).requireData().pages
	}

	fun extractSlug(rawUrl: String): String {
		val trimmed = rawUrl.trim()
		val candidate = when {
			trimmed.startsWith("{") -> runCatching {
				json.decodeFromString<LegacyMangaUrlDto>(trimmed).slug
			}.getOrDefault(trimmed)

			trimmed.startsWith("http://") || trimmed.startsWith("https://") -> {
				val segments = trimmed.toHttpUrlOrNull()?.pathSegments?.filter { it.isNotEmpty() }.orEmpty()
				if (segments.size >= 2 && (segments[0] == "manga" || segments[0] == "series")) {
					segments[1]
				} else {
					segments.lastOrNull() ?: trimmed
				}
			}

			else -> trimmed
				.removePrefix("/manga/")
				.removePrefix("/series/")
				.removePrefix("manga/")
				.removePrefix("series/")
		}
		return candidate.substringBefore('?').substringBefore('#').trim('/')
	}

	fun extractChapterKey(rawUrl: String): Pair<String, String>? {
		val clean = rawUrl.trim().substringBefore('?').substringBefore('#')
		val match = legacyChapterRegex.find(clean) ?: return null
		return match.groupValues[1] to match.groupValues[2]
	}

	fun formatChapterNumber(chapterNumber: Float): String {
		val text = chapterNumber.toString()
		return if (text.endsWith(".0")) text.dropLast(2) else text
	}

	fun cleanChapterTitle(rawTitle: String?, number: String): String {
		val match = chapterTitleRegex.findAll(rawTitle.orEmpty()).lastOrNull()
			?: return "Chapter $number"
		val matched = match.value.trim()
		return if (matched.startsWith("chapter", ignoreCase = true)) {
			"Chapter${matched.substring(7)}"
		} else {
			matched
		}
	}

	fun parseState(raw: String?): MangaState? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
		"ongoing" -> MangaState.ONGOING
		"completed" -> MangaState.FINISHED
		"hiatus" -> MangaState.PAUSED
		"cancelled", "canceled", "dropped" -> MangaState.ABANDONED
		else -> null
	}

	fun parseIsoTimestamp(raw: String?): Long {
		if (raw.isNullOrBlank()) return 0L
		return runCatching {
			Instant.parse(raw.trim()).toEpochMilli()
		}.getOrDefault(0L)
	}

	private fun normalizeRating(raw: Float?): Float {
		if (raw == null || raw <= 0f) return RATING_UNKNOWN
		return if (raw > 1f) (raw / 10f).coerceIn(0f, 1f) else raw.coerceIn(0f, 1f)
	}
}
