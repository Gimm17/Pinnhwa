package io.github.landwarderer.futon.core.parser

import okhttp3.Headers
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.model.ContentRating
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
import org.koitharu.kotatsu.parsers.util.parseHtml
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.parsers.util.toAbsoluteUrl
import org.koitharu.kotatsu.parsers.util.urlEncoded
import java.security.MessageDigest
import java.util.Base64
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Custom parser override for Softkomik (`softkomik.app` + `v2.softkomik.org`).
 * Decrypts Next.js `pageProps._stk` payloads natively without requiring fragile session hashes
 * or WebView interception.
 */
class SoftkomikV2Parser(
	context: MangaLoaderContext,
) : PagedMangaParser(context, MangaParserSource.SOFTKOMIK, pageSize = 24) {

	override val configKeyDomain = ConfigKey.Domain("softkomik.app", "softkomik.co")

	private val apiUrl = "https://v2.softkomik.org"
	private val coverUrl = "https://cover.softdevices.my.id/softkomik-cover"
	private val primaryCdnUrl = "https://psy1.komik.im"
	private val secondaryCdnUrl = "https://image.komik.im/softkomik"
	private val tagsCache = ConcurrentHashMap<String, Set<MangaTag>>()

	override val availableSortOrders: Set<SortOrder> = EnumSet.of(
		SortOrder.NEWEST,
		SortOrder.POPULARITY,
	)

	override val filterCapabilities = MangaListFilterCapabilities(
		isSearchSupported = true,
		isSearchWithFiltersSupported = false,
		isMultipleTagsSupported = false,
	)

	override fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>) {
		super.onCreateConfig(keys)
		keys.add(userAgentKey)
	}

	override fun getRequestHeaders(): Headers = super.getRequestHeaders().newBuilder()
		.set("Referer", "https://$domain/")
		.set("Origin", "https://$domain")
		.build()

	override suspend fun getFilterOptions() = MangaListFilterOptions(
		availableTags = fetchAvailableTags(),
	)

	private suspend fun fetchAvailableTags(): Set<MangaTag> {
		tagsCache["all"]?.let { return it }
		return runCatchingCancellable {
			val doc = webClient.httpGet("https://$domain/komik/library", getRequestHeaders()).parseHtml()
			val pageProps = extractPageProps(doc) ?: return@runCatchingCancellable emptySet()
			val arr = pageProps.optJSONArray("genre") ?: return@runCatchingCancellable emptySet()
			val tags = LinkedHashSet<MangaTag>(arr.length())
			for (i in 0 until arr.length()) {
				val jo = arr.optJSONObject(i) ?: continue
				val value = jo.optString("value", "").ifEmpty { jo.optString("label", "") }
				val label = jo.optString("label", "").ifEmpty { value }
				if (value.isNotEmpty() && label.isNotEmpty()) {
					tags.add(MangaTag(title = label, key = value, source = source))
				}
			}
			tags
		}.getOrDefault(emptySet()).also { tagsCache["all"] = it }
	}

	override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
		val query = filter.query?.trim().orEmpty()
		if (query.isNotEmpty()) {
			if (page > 1) return emptyList()
			return searchByQuery(query)
		}

		val sortBy = if (order == SortOrder.POPULARITY) "popular" else "newKomik"
		val genre = filter.tags.firstOrNull()?.key
		val url = buildString {
			append("https://").append(domain).append("/komik/library?sortBy=").append(sortBy)
			append("&page=").append(page)
			if (!genre.isNullOrEmpty()) append("&genre=").append(genre.urlEncoded())
		}

		val doc = webClient.httpGet(url, getRequestHeaders()).parseHtml()
		val pageProps = extractPageProps(doc) ?: return emptyList()
		val libData = pageProps.optJSONObject("libData") ?: pageProps
		val dataArray = libData.optJSONArray("data") ?: return emptyList()
		return parseListData(dataArray)
	}

	private suspend fun searchByQuery(query: String): List<Manga> {
		val url = "https://$domain/api/content/search?name=${query.trim().take(100).urlEncoded()}"
		val headers = getRequestHeaders().newBuilder()
			.set("Accept", "application/json")
			.build()
		val dataArray = webClient.httpGet(url, headers).parseJson().optJSONArray("data") ?: return emptyList()
		return parseListData(dataArray)
	}

	private fun parseListData(dataArray: JSONArray): List<Manga> {
		val result = ArrayList<Manga>(dataArray.length())
		for (i in 0 until dataArray.length()) {
			val jo = dataArray.optJSONObject(i) ?: continue
			val slug = jo.optString("title_slug", "").ifEmpty { jo.optString("id", "") }
			if (slug.isEmpty()) continue
			val gambar = jo.optString("gambar", "").removePrefix("/")
			result.add(
				Manga(
					id = generateUid(slug),
					title = jo.optString("title", "Untitled"),
					altTitles = emptySet(),
					url = "/$slug",
					publicUrl = "https://$domain/$slug",
					rating = RATING_UNKNOWN,
					contentRating = ContentRating.SAFE,
					coverUrl = if (gambar.isNotEmpty()) "$coverUrl/$gambar" else "",
					tags = emptySet(),
					state = parseStatus(jo.optString("status")),
					authors = emptySet(),
					source = source,
				),
			)
		}
		return result
	}

	override suspend fun getDetails(manga: Manga): Manga {
		val slug = manga.url.trim('/').substringBefore('/')
		val doc = webClient.httpGet("https://$domain/$slug", getRequestHeaders()).parseHtml()
		val pageProps = extractDecryptedPageProps(doc)
		val detail = pageProps?.optJSONObject("data")

		val title = detail?.optString("title")?.takeIf { it.isNotBlank() } ?: manga.title
		val gambar = detail?.optString("gambar", "")?.removePrefix("/") ?: ""
		val coverImg = if (gambar.isNotEmpty()) "$coverUrl/$gambar" else manga.coverUrl
		val description = detail?.optString("sinopsis")?.takeIf { it.isNotBlank() }
		val author = detail?.optString("author")?.takeIf { it.isNotBlank() }
		val state = parseStatus(detail?.optString("status"))

		val tags = LinkedHashSet<MangaTag>()
		detail?.optJSONArray("Genre")?.let { arr ->
			for (i in 0 until arr.length()) {
				val name = arr.optString(i, "").trim()
				if (name.isNotEmpty()) tags.add(MangaTag(name, name.lowercase(), source))
			}
		}

		val chapters = fetchChapterList(slug)
		return manga.copy(
			publicUrl = "https://$domain/$slug",
			title = title,
			coverUrl = coverImg,
			description = description,
			tags = tags,
			authors = setOfNotNull(author),
			state = state,
			chapters = chapters,
		)
	}

	private suspend fun fetchChapterList(slug: String): List<MangaChapter> {
		val url = "$apiUrl/komik/$slug/chapter?limit=9999999"
		val headers = getRequestHeaders().newBuilder()
			.set("Accept", "application/json")
			.build()
		val json = webClient.httpGet(url, headers).parseJson()
		val chapterArray = json.optJSONArray("chapter") ?: return emptyList()
		val chapters = ArrayList<MangaChapter>(chapterArray.length())
		for (i in 0 until chapterArray.length()) {
			val ch = chapterArray.optJSONObject(i) ?: continue
			val chStr = ch.optString("chapter", "")
			if (chStr.isEmpty()) continue
			val number = chStr.toFloatOrNull() ?: chStr.substringBefore('.').toFloatOrNull() ?: continue
			val chapterUrl = "/$slug/chapter/$chStr"
			chapters.add(
				MangaChapter(
					id = generateUid(chapterUrl),
					title = "Chapter ${formatChapterDisplay(chStr)}",
					url = chapterUrl,
					number = number,
					volume = 0,
					scanlator = null,
					uploadDate = 0L,
					branch = null,
					source = source,
				),
			)
		}
		chapters.sortBy { it.number }
		return chapters
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
		val url = chapter.url.substringBefore('#').toAbsoluteUrl(domain)
		val doc = webClient.httpGet(url, getRequestHeaders()).parseHtml()
		val pageProps = extractDecryptedPageProps(doc) ?: return emptyList()
		val outerData = pageProps.optJSONObject("data")
		val chapterData = outerData?.optJSONObject("data") ?: outerData

		val imgList = pageProps.optJSONArray("imgList")?.takeIf { it.length() > 0 }
			?: chapterData?.optJSONArray("imageSrc")?.takeIf { it.length() > 0 }
			?: return emptyList()

		val isInter2 = chapterData?.optBoolean("storageInter2", false) ?: false
		val host = if (isInter2) secondaryCdnUrl else primaryCdnUrl

		return (0 until imgList.length()).mapNotNull { i ->
			val path = imgList.optString(i, "").removePrefix("/")
			if (path.isEmpty()) return@mapNotNull null
			val pageUrl = if (path.startsWith("http://") || path.startsWith("https://")) {
				path
			} else {
				"$host/$path?id=$IMAGE_ID_PARAM"
			}
			MangaPage(
				id = generateUid(pageUrl),
				url = pageUrl,
				preview = null,
				source = source,
			)
		}
	}

	private fun parseStatus(text: String?): MangaState? = when {
		text == null -> null
		text.contains("ongoing", ignoreCase = true) -> MangaState.ONGOING
		text.contains("tamat", ignoreCase = true) ||
			text.contains("completed", ignoreCase = true) -> MangaState.FINISHED
		else -> null
	}

	private fun formatChapterDisplay(chStr: String): String {
		val parts = chStr.split('.')
		val numPart = parts[0].toFloatOrNull() ?: return chStr
		val formatted = if (numPart == numPart.toLong().toFloat()) {
			numPart.toLong().toString()
		} else {
			numPart.toString().trimEnd('0').trimEnd('.')
		}
		val suffix = parts.drop(1).joinToString(".")
		return if (suffix.isNotEmpty()) "$formatted.$suffix" else formatted
	}

	private fun extractPageProps(doc: Document): JSONObject? {
		val raw = doc.selectFirst("script#__NEXT_DATA__")?.data() ?: return null
		return runCatching {
			JSONObject(raw).optJSONObject("props")?.optJSONObject("pageProps")
		}.getOrNull()
	}

	private fun extractDecryptedPageProps(doc: Document): JSONObject? {
		val pageProps = extractPageProps(doc) ?: return null
		val stk = pageProps.optString("_stk", "").takeIf { it.isNotEmpty() } ?: return pageProps
		return runCatching {
			JSONObject(CryptoJsCodec.decryptAes(stk, PAGE_PROPS_KEY))
		}.getOrNull()
	}

	internal object CryptoJsCodec {
		fun decryptAes(base64Cipher: String, passphrase: String): String {
			val raw = Base64.getDecoder().decode(base64Cipher)
			require(raw.size > 16 && String(raw, 0, 8, Charsets.US_ASCII) == "Salted__") {
				"Invalid CryptoJS OpenSSL header"
			}
			val salt = raw.copyOfRange(8, 16)
			val ciphertext = raw.copyOfRange(16, raw.size)
			val passBytes = passphrase.toByteArray(Charsets.UTF_8)
			val md5 = MessageDigest.getInstance("MD5")
			val keyAndIv = ByteArray(48)
			var offset = 0
			var prev = ByteArray(0)
			while (offset < 48) {
				md5.reset()
				md5.update(prev)
				md5.update(passBytes)
				md5.update(salt)
				prev = md5.digest()
				val copyLen = minOf(prev.size, 48 - offset)
				System.arraycopy(prev, 0, keyAndIv, offset, copyLen)
				offset += copyLen
			}
			val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
			cipher.init(
				Cipher.DECRYPT_MODE,
				SecretKeySpec(keyAndIv.copyOfRange(0, 32), "AES"),
				IvParameterSpec(keyAndIv.copyOfRange(32, 48)),
			)
			return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
		}
	}

	private companion object {
		private const val PAGE_PROPS_KEY = "nYTInq9MwR4pWa8yeXtu/2iO3t9nGP65WHpWEvqpEdU="
		private const val IMAGE_ID_PARAM = "T4Kmwztku"
	}
}
