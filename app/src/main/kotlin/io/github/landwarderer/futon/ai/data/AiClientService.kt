package io.github.landwarderer.futon.ai.data

import android.os.SystemClock
import io.github.landwarderer.futon.ai.domain.AiConnectionTestResult
import io.github.landwarderer.futon.ai.domain.AiNotConfiguredException
import io.github.landwarderer.futon.ai.domain.AiProvider
import io.github.landwarderer.futon.ai.domain.AiQuotaExceededException
import io.github.landwarderer.futon.ai.domain.AiUsageSnapshot
import io.github.landwarderer.futon.core.network.BaseHttpClient
import io.github.landwarderer.futon.core.prefs.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.koitharu.kotatsu.parsers.util.await
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiClientService @Inject constructor(
	@BaseHttpClient baseHttpClient: OkHttpClient,
	private val settings: AppSettings,
	val json: Json,
) {

	private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
		.readTimeout(90, TimeUnit.SECONDS)
		.writeTimeout(60, TimeUnit.SECONDS)
		.build()

	fun getUsageSnapshot(): AiUsageSnapshot {
		val today = LocalDate.now().toString()
		return AiUsageSnapshot(
			usedToday = settings.getAiUsageCountForDate(today),
			dailyLimit = settings.aiDailyLimit,
		)
	}

	fun resetDailyUsage() {
		settings.resetAiUsageCount(LocalDate.now().toString())
	}

	fun isConfigured(): Boolean = settings.isAiEnabled && !settings.aiApiKey.isNullOrBlank()

	suspend fun generateText(
		systemPrompt: String,
		userPrompt: String,
		expectJson: Boolean = false,
		maxTokens: Int = 2048,
	): String = executeRequest(
		systemPrompt = systemPrompt,
		userPrompt = userPrompt,
		imageBytes = null,
		mimeType = "image/jpeg",
		expectJson = expectJson,
		maxTokens = maxTokens,
		countQuota = true,
	)

	suspend fun generateVision(
		systemPrompt: String,
		userPrompt: String,
		imageBytes: ByteArray,
		mimeType: String = "image/jpeg",
		expectJson: Boolean = true,
		maxTokens: Int = 3072,
	): String = executeRequest(
		systemPrompt = systemPrompt,
		userPrompt = userPrompt,
		imageBytes = imageBytes,
		mimeType = mimeType,
		expectJson = expectJson,
		maxTokens = maxTokens,
		countQuota = true,
	)

	suspend fun testConnection(): AiConnectionTestResult {
		val provider = AiProvider.fromId(settings.aiProviderId)
		val model = settings.aiModel?.takeIf { it.isNotBlank() } ?: provider.defaultModel
		val apiKey = settings.aiApiKey?.takeIf { it.isNotBlank() }
			?: throw AiNotConfiguredException("API key is empty")
		val startMs = SystemClock.elapsedRealtime()
		val reply = executeRaw(
			provider = provider,
			model = model,
			apiKey = apiKey,
			systemPrompt = "You are a concise health-check responder.",
			userPrompt = "Reply strictly with: Pinnhwa AI ready",
			imageBytes = null,
			mimeType = "image/jpeg",
			expectJson = false,
			maxTokens = 32,
		)
		val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
		return AiConnectionTestResult(
			provider = provider,
			model = model,
			latencyMs = latency,
			replyPreview = reply.trim().take(120),
		)
	}

	private suspend fun executeRequest(
		systemPrompt: String,
		userPrompt: String,
		imageBytes: ByteArray?,
		mimeType: String,
		expectJson: Boolean,
		maxTokens: Int,
		countQuota: Boolean,
	): String {
		if (!settings.isAiEnabled) {
			throw AiNotConfiguredException("Pinnhwa AI is disabled in Settings -> Services -> Pinnhwa AI")
		}
		val apiKey = settings.aiApiKey?.takeIf { it.isNotBlank() }
			?: throw AiNotConfiguredException("Missing AI API key in Settings -> Services -> Pinnhwa AI")
		val today = LocalDate.now().toString()
		val limit = settings.aiDailyLimit
		val used = settings.getAiUsageCountForDate(today)
		if (limit > 0 && used >= limit) {
			throw AiQuotaExceededException(used, limit)
		}
		val provider = AiProvider.fromId(settings.aiProviderId)
		val model = settings.aiModel?.takeIf { it.isNotBlank() } ?: provider.defaultModel
		if (countQuota) {
			settings.incrementAiUsageCount(today)
		}
		return executeRaw(
			provider = provider,
			model = model,
			apiKey = apiKey,
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBytes = imageBytes,
			mimeType = mimeType,
			expectJson = expectJson,
			maxTokens = maxTokens,
		)
	}

	private suspend fun executeRaw(
		provider: AiProvider,
		model: String,
		apiKey: String,
		systemPrompt: String,
		userPrompt: String,
		imageBytes: ByteArray?,
		mimeType: String,
		expectJson: Boolean,
		maxTokens: Int,
	): String = withContext(Dispatchers.IO) {
		val baseUrl = AiPayloadCodec.normalizeBaseUrl(settings.aiBaseUrl, provider)
		val url = AiPayloadCodec.buildEndpointUrl(provider, baseUrl, model, apiKey)
		val imageB64 = imageBytes?.let(AiPayloadCodec::encodeBase64)
		val payload = AiPayloadCodec.buildRequestBody(
			provider = provider,
			model = model,
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBase64 = imageB64,
			mimeType = mimeType,
			expectJson = expectJson,
			maxTokens = maxTokens,
		)
		val requestBuilder = Request.Builder()
			.url(url)
			.post(payload.toRequestBody(JSON_MEDIA_TYPE))
			.header("Accept", "application/json")
		when (provider) {
			AiProvider.GEMINI -> Unit
			AiProvider.ANTHROPIC -> {
				requestBuilder.header("x-api-key", apiKey)
				requestBuilder.header("anthropic-version", "2023-06-01")
			}

			AiProvider.OPENROUTER -> {
				requestBuilder.header("Authorization", "Bearer $apiKey")
				requestBuilder.header("HTTP-Referer", "https://github.com/AppFuton/Futon")
				requestBuilder.header("X-Title", "Pinnhwa")
			}

			AiProvider.OPENAI,
			AiProvider.CUSTOM -> {
				requestBuilder.header("Authorization", "Bearer $apiKey")
			}
		}
		httpClient.newCall(requestBuilder.build()).await().use { response ->
			val rawBody = response.body.string()
			if (!response.isSuccessful) {
				val snippet = rawBody.take(280).ifBlank { response.message }
				throw IllegalStateException("AI HTTP ${response.code}: $snippet")
			}
			val text = AiPayloadCodec.extractTextFromResponse(provider, rawBody, json)
			if (expectJson) AiPayloadCodec.extractJsonBlock(text) else text
		}
	}

	companion object {
		private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
	}
}
