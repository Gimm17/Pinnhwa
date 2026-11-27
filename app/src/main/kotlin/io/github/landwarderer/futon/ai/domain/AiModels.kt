package io.github.landwarderer.futon.ai.domain

import kotlinx.serialization.Serializable

@Serializable
data class TranslatedBubble(
	val ymin: Int = 0,
	val xmin: Int = 0,
	val ymax: Int = 0,
	val xmax: Int = 0,
	val original: String = "",
	val translated: String = "",
	val speaker: String = "",
)

@Serializable
data class PageTranslationPayload(
	val bubbles: List<TranslatedBubble> = emptyList(),
	val summary: String = "",
)

data class PageTranslationResult(
	val pageId: Long,
	val targetLanguage: String,
	val bubbles: List<TranslatedBubble>,
	val fullTranscript: String,
	val fromCache: Boolean,
)

@Serializable
data class RecapCharacter(
	val name: String = "",
	val role: String = "",
	val status: String = "",
)

@Serializable
data class MangaRecapPayload(
	val summary: String = "",
	val keyEvents: List<String> = emptyList(),
	val characters: List<RecapCharacter> = emptyList(),
	val cliffhanger: String = "",
)

data class MangaRecapResult(
	val mangaId: Long,
	val upToChapterId: Long,
	val upToChapterTitle: String,
	val targetLanguage: String,
	val summary: String,
	val keyEvents: List<String>,
	val characters: List<RecapCharacter>,
	val cliffhangerHook: String,
	val fromCache: Boolean,
)

@Serializable
data class VibeRecommendation(
	val title: String = "",
	val searchQuery: String = "",
	val reason: String = "",
	val tags: List<String> = emptyList(),
	val vibeMatchScore: Int = 90,
)

@Serializable
data class VibeDiscoveryPayload(
	val recommendations: List<VibeRecommendation> = emptyList(),
)

data class AiConnectionTestResult(
	val provider: AiProvider,
	val model: String,
	val latencyMs: Long,
	val replyPreview: String,
)

data class AiUsageSnapshot(
	val usedToday: Int,
	val dailyLimit: Int,
) {
	val isLimitReached: Boolean
		get() = dailyLimit > 0 && usedToday >= dailyLimit
}

class AiNotConfiguredException(message: String) : IllegalStateException(message)

class AiQuotaExceededException(val used: Int, val limit: Int) :
	IllegalStateException("Daily Pinnwha AI request limit reached ($used/$limit)")
