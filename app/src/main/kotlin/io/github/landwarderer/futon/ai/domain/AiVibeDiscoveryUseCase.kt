package io.github.landwarderer.futon.ai.domain

import io.github.landwarderer.futon.ai.data.AiClientService
import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.prefs.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiVibeDiscoveryUseCase @Inject constructor(
	private val db: MangaDatabase,
	private val settings: AppSettings,
	private val aiClientService: AiClientService,
) {

	suspend fun discoverByVibe(prompt: String): List<VibeRecommendation> = withContext(Dispatchers.IO) {
		val targetLang = settings.aiTargetLanguage
		val cleanPrompt = prompt.trim()
		require(cleanPrompt.isNotEmpty()) { "Vibe prompt cannot be empty" }

		val systemPrompt = buildSystemPrompt(targetLang)
		val userPrompt = """
			Recommend 7 real, well-known manhwa, manga, or webtoons matching this reader vibe/request:
			"$cleanPrompt"
			Provide accurate canonical English/Romanized titles for searchQuery so users can find them cleanly in scanlation sources.
		""".trimIndent()

		callAndParse(systemPrompt, userPrompt)
	}

	suspend fun discoverFromLibrary(): List<VibeRecommendation> = withContext(Dispatchers.IO) {
		val targetLang = settings.aiTargetLanguage
		val favs = db.getFavouritesDao().findLast(15)
		val history = db.getHistoryDao().findAll(0, 15)

		val titles = LinkedHashSet<String>()
		val tagWeights = LinkedHashMap<String, Int>()

		for (f in favs) {
			titles.add(f.manga.title)
			f.tags.forEach { tagWeights[it.title] = (tagWeights[it.title] ?: 0) + 2 }
		}
		for (h in history) {
			titles.add(h.manga.title)
			h.tags.forEach { tagWeights[it.title] = (tagWeights[it.title] ?: 0) + 1 }
		}

		if (titles.isEmpty()) {
			throw IllegalStateException("LIBRARY_EMPTY")
		}

		val topTags = tagWeights.entries
			.sortedByDescending { it.value }
			.take(10)
			.joinToString(", ") { it.key }

		val systemPrompt = buildSystemPrompt(targetLang)
		val userPrompt = buildString {
			append("The user loves these series already in their library:\n")
			titles.take(20).forEach { append("- ").append(it).append('\n') }
			if (topTags.isNotBlank()) {
				append("\nTheir strongest recurring genres/tags: ").append(topTags).append('\n')
			}
			append(
				"\nRecommend 7 DIFFERENT manhwa/manga/webtoons NOT already in the list above that share their taste, pacing, or vibe. " +
					"Keep searchQuery short and canonical for search.",
			)
		}

		callAndParse(systemPrompt, userPrompt)
	}

	private suspend fun callAndParse(systemPrompt: String, userPrompt: String): List<VibeRecommendation> {
		val rawJson = aiClientService.generateText(
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			expectJson = true,
			maxTokens = 2048,
		)
		val payload = runCatchingCancellable {
			aiClientService.json.decodeFromString<VibeDiscoveryPayload>(rawJson)
		}.getOrElse {
			VibeDiscoveryPayload(recommendations = emptyList())
		}
		return payload.recommendations
			.filter { it.title.isNotBlank() }
			.map { rec ->
				val cleanTitle = AiTextFormatter.sanitizePlainText(rec.title, stripListMarkers = true)
				val cleanReason = AiTextFormatter.sanitizePlainText(rec.reason, stripListMarkers = true)
				val cleanQuery = AiTextFormatter.sanitizePlainText(rec.searchQuery, stripListMarkers = true)
					.ifBlank { cleanTitle }
				rec.copy(
					title = cleanTitle,
					searchQuery = cleanQuery,
					reason = cleanReason,
				)
			}
	}

	private fun buildSystemPrompt(targetLang: String): String = """
		You are an expert manhwa, manga, and webtoon curator.
		STRICT RULE: Write every "reason" field 100% in $targetLang. Do NOT use Markdown symbols (**, *, __, ##, backticks) inside any string.
		Return ONLY valid JSON matching this schema:
		{
		  "recommendations": [
		    {
		      "title": "Display Title",
		      "searchQuery": "Short canonical title for source search",
		      "reason": "1-2 vivid sentences in $targetLang explaining why it fits the vibe without spoilers",
		      "tags": ["Tag1", "Tag2", "Tag3"],
		      "vibeMatchScore": 94
		    }
		  ]
		}
	""".trimIndent()
}
