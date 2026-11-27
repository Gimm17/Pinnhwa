package io.github.landwarderer.futon.ai.domain

import io.github.landwarderer.futon.ai.data.AiClientService
import io.github.landwarderer.futon.ai.data.db.AiMangaRecapEntity
import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.prefs.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiRecapUseCase @Inject constructor(
	private val db: MangaDatabase,
	private val settings: AppSettings,
	private val aiClientService: AiClientService,
) {

	@Serializable
	private data class StoredRecapV2(
		val summary: String = "",
		val keyEvents: List<String> = emptyList(),
	)

	suspend fun generateRecap(
		manga: Manga,
		chapters: List<MangaChapter>,
		upToChapterId: Long,
		forceRefresh: Boolean = false,
	): MangaRecapResult = withContext(Dispatchers.IO) {
		val targetLang = settings.aiTargetLanguage
		val readIndex = if (upToChapterId != 0L) {
			chapters.indexOfFirst { it.id == upToChapterId }
		} else {
			-1
		}
		val readSlice = if (readIndex >= 0) chapters.take(readIndex + 1) else emptyList()
		val currentChapter = readSlice.lastOrNull()
		val cacheChapterId = currentChapter?.id ?: 0L
		val cacheChapterNumber = currentChapter?.number ?: 0f
		val upToLabel = currentChapter?.title?.takeIf { it.isNotBlank() }
			?: if (cacheChapterNumber > 0f) "Chapter ${cacheChapterNumber.toInt()}" else ""

		val dao = db.getAiCacheDao()
		if (!forceRefresh) {
			dao.getMangaRecap(manga.id, cacheChapterId, targetLang)?.let { cached ->
				if (cached.summaryText.startsWith(CACHE_V2_PREFIX)) {
					val stored = decodeStoredV2(cached.summaryText)
					return@withContext MangaRecapResult(
						mangaId = manga.id,
						upToChapterId = cacheChapterId,
						upToChapterTitle = upToLabel,
						targetLanguage = targetLang,
						summary = stored.summary,
						keyEvents = stored.keyEvents,
						characters = parseCharacters(cached.charactersJson),
						cliffhangerHook = AiTextFormatter.sanitizePlainText(cached.cliffhangerHook),
						fromCache = true,
					)
				}
			}
		}

		val sampledReadChapters = sampleChapterSlice(readSlice)
		val tagsText = manga.tags.joinToString(", ") { it.title }.ifBlank { "Tidak diketahui" }
		val synopsisText = manga.description?.trim().orEmpty().take(2000).ifBlank { "Tidak ada sinopsis." }

		val isIndonesian = targetLang.contains("indo", ignoreCase = true)

		val chapterContext = if (sampledReadChapters.isEmpty()) {
			if (isIndonesian) {
				"Pembaca BELUM membaca chapter sama sekali. Berikan hanya ringkasan premis awal tanpa spoiler."
			} else {
				"The reader has NOT read any chapters yet. Give only a spoiler-free premise overview."
			}
		} else {
			buildString {
				append(
					if (isIndonesian) {
						"Pembaca baru membaca HINGGA: $upToLabel\nDaftar chapter yang SUDAH dibaca (DILARANG keras membocorkan peristiwa setelah chapter terakhir ini):\n"
					} else {
						"The reader has read ONLY up to: $upToLabel\nRead chapters (NEVER spoil past the final listed chapter):\n"
					},
				)
				sampledReadChapters.forEach { ch ->
					append("- Ch ").append(ch.number).append(": ").append(ch.title ?: "Tanpa judul").append('\n')
				}
			}
		}

		val systemPrompt = if (isIndonesian) {
			"""
				Kamu adalah asisten rekap cerita manhwa/manga anti-spoiler yang menulis 100% dalam $targetLang yang rapi, alami, dan mudah dibaca.
				ATURAN KETAT:
				1. WAJIB menulis SELURUH output (summary, key_events, role, status, cliffhanger) dalam $targetLang, meskipun sinopsis atau judul chapter aslinya berbahasa Inggris/Korea/Jepang.
				2. DILARANG membocorkan peristiwa setelah chapter terakhir yang sudah dibaca.
				3. DILARANG memakai simbol Markdown apa pun seperti **, *, __, ##, atau backtick di dalam teks. Tulis teks bersih dan rapi.
				4. Kembalikan HANYA JSON valid dengan skema berikut:
				{
				  "summary": "2 paragraf ringkas namun jelas mengenai latar dunia, premis awal, dan perkembangan cerita sampai titik baca saat ini (dipisah dengan \\n\\n).",
				  "key_events": [
				    "Poin alur penting pertama dalam 1 kalimat ringkas.",
				    "Poin alur penting kedua dalam 1 kalimat ringkas.",
				    "Poin alur penting ketiga dalam 1 kalimat ringkas."
				  ],
				  "characters": [
				    {"name": "Nama Karakter", "role": "Protagonis / Sekutu / Rival / Antagonis", "status": "1 kalimat ringkas kondisi dan perannya sejauh ini"}
				  ],
				  "cliffhanger": "1-2 kalimat mengenai situasi dan konflik terkini di posisi baca pembaca."
				}
				Batasi daftar characters 3-6 tokoh utama yang sudah muncul sampai titik ini.
			""".trimIndent()
		} else {
			"""
				You are an anti-spoiler manhwa/manga story recap assistant.
				STRICT RULES:
				1. Write 100% of ALL text values (summary, key_events, role, status, cliffhanger) strictly in: $targetLang. Translate/adapt even if the source synopsis or chapter titles are in English or another language.
				2. NEVER spoil or hint at events beyond the reader's current chapter checkpoint.
				3. NEVER use any Markdown symbols such as **, *, __, ##, or backticks inside JSON strings. Use clean plain prose only.
				4. Return ONLY valid JSON matching this schema:
				{
				  "summary": "2 clean, well-structured paragraphs separated by \\n\\n covering premise and story progression up to the checkpoint.",
				  "key_events": [
				    "Concise key milestone 1",
				    "Concise key milestone 2",
				    "Concise key milestone 3"
				  ],
				  "characters": [
				    {"name": "Character Name", "role": "Protagonist / Ally / Rival / Antagonist (localized in $targetLang)", "status": "1 concise sentence on current status without spoilers"}
				  ],
				  "cliffhanger": "1-2 concise sentences on current stakes at this bookmark."
				}
				Keep characters to 3-6 key figures introduced so far.
			""".trimIndent()
		}

		val userPrompt = buildString {
			append("Bahasa Output Wajib / Required Output Language: ").append(targetLang).append("\n\n")
			append("Judul: ").append(manga.title).append('\n')
			if (manga.altTitles.isNotEmpty()) {
				append("Judul Alternatif: ").append(manga.altTitles.joinToString(", ")).append('\n')
			}
			append("Genre/Tag: ").append(tagsText).append('\n')
			append("Sinopsis: ").append(synopsisText).append("\n\n")
			append(chapterContext)
		}

		val rawJson = aiClientService.generateText(
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			expectJson = true,
			maxTokens = 2400,
		)

		val payload = runCatchingCancellable {
			AiTextFormatter.parseRecapPayload(rawJson, aiClientService.json)
		}.getOrElse {
			MangaRecapPayload(
				summary = AiTextFormatter.sanitizePlainText(raw = rawJson.take(1500)),
			)
		}

		val cleanSummary = payload.summary.ifBlank {
			if (isIndonesian) "Ringkasan belum tersedia." else "No recap generated."
		}
		val cleanEvents = payload.keyEvents
		val cleanChars = payload.characters.filter { it.name.isNotBlank() }
		val cleanCliffhanger = payload.cliffhanger
		val charsJson = aiClientService.json.encodeToString(cleanChars)
		val encodedSummary = encodeStoredV2(StoredRecapV2(cleanSummary, cleanEvents))

		dao.upsertMangaRecap(
			AiMangaRecapEntity(
				mangaId = manga.id,
				upToChapterId = cacheChapterId,
				targetLang = targetLang,
				upToChapterNumber = cacheChapterNumber,
				summaryText = encodedSummary,
				charactersJson = charsJson,
				cliffhangerHook = cleanCliffhanger,
				updatedAt = System.currentTimeMillis(),
			),
		)

		MangaRecapResult(
			mangaId = manga.id,
			upToChapterId = cacheChapterId,
			upToChapterTitle = upToLabel,
			targetLanguage = targetLang,
			summary = cleanSummary,
			keyEvents = cleanEvents,
			characters = cleanChars,
			cliffhangerHook = cleanCliffhanger,
			fromCache = false,
		)
	}

	private fun encodeStoredV2(stored: StoredRecapV2): String {
		return CACHE_V2_PREFIX + aiClientService.json.encodeToString(stored)
	}

	private fun decodeStoredV2(raw: String): StoredRecapV2 {
		val payload = raw.removePrefix(CACHE_V2_PREFIX)
		return runCatching {
			val decoded = aiClientService.json.decodeFromString<StoredRecapV2>(payload)
			decoded.copy(
				summary = AiTextFormatter.sanitizePlainText(decoded.summary),
				keyEvents = decoded.keyEvents.mapNotNull {
					AiTextFormatter.sanitizePlainText(it, stripListMarkers = true).takeIf(String::isNotBlank)
				},
			)
		}.getOrElse {
			StoredRecapV2(summary = AiTextFormatter.sanitizePlainText(payload))
		}
	}

	private fun parseCharacters(jsonStr: String): List<RecapCharacter> {
		return runCatching {
			aiClientService.json.decodeFromString<List<RecapCharacter>>(jsonStr).map { ch ->
				ch.copy(
					name = AiTextFormatter.sanitizePlainText(ch.name, stripListMarkers = true),
					role = AiTextFormatter.sanitizePlainText(ch.role, stripListMarkers = true),
					status = AiTextFormatter.sanitizePlainText(ch.status, stripListMarkers = true),
				)
			}
		}.getOrDefault(emptyList())
	}

	private fun sampleChapterSlice(slice: List<MangaChapter>): List<MangaChapter> {
		if (slice.size <= 45) return slice
		return slice.take(5) + slice.takeLast(40)
	}

	companion object {
		private const val CACHE_V2_PREFIX = "[PINNWHA_RECAP_V2]"
	}
}
