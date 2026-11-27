package io.github.landwarderer.futon.ai.data

import android.util.Base64
import io.github.landwarderer.futon.ai.domain.AiProvider
import io.github.landwarderer.futon.ai.domain.PageTranslationPayload
import io.github.landwarderer.futon.ai.domain.TranslatedBubble
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

internal object AiPayloadCodec {

	fun normalizeBaseUrl(rawUrl: String?, provider: AiProvider): String {
		val base = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: provider.defaultBaseUrl
		val clean = base.trimEnd('/')
		return if (clean.startsWith("http://") || clean.startsWith("https://")) {
			clean
		} else {
			"https://$clean"
		}
	}

	fun buildEndpointUrl(
		provider: AiProvider,
		baseUrl: String,
		model: String,
		apiKey: String,
	): String = when (provider) {
		AiProvider.GEMINI -> "$baseUrl/models/$model:generateContent?key=$apiKey"
		AiProvider.ANTHROPIC -> "$baseUrl/messages"
		AiProvider.OPENAI,
		AiProvider.OPENROUTER,
		AiProvider.CUSTOM -> "$baseUrl/chat/completions"
	}

	fun buildRequestBody(
		provider: AiProvider,
		model: String,
		systemPrompt: String,
		userPrompt: String,
		imageBase64: String? = null,
		mimeType: String = "image/jpeg",
		expectJson: Boolean = false,
		maxTokens: Int = 2048,
	): String = when (provider) {
		AiProvider.GEMINI -> buildGeminiBody(
			model = model,
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBase64 = imageBase64,
			mimeType = mimeType,
			expectJson = expectJson,
			maxTokens = maxTokens,
		)

		AiProvider.ANTHROPIC -> buildAnthropicBody(
			model = model,
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBase64 = imageBase64,
			mimeType = mimeType,
			maxTokens = maxTokens,
		)

		AiProvider.OPENAI,
		AiProvider.OPENROUTER,
		AiProvider.CUSTOM -> buildOpenAiBody(
			model = model,
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBase64 = imageBase64,
			mimeType = mimeType,
			expectJson = expectJson,
			maxTokens = maxTokens,
		)
	}

	fun extractTextFromResponse(provider: AiProvider, responseBody: String, json: Json): String {
		val root = json.parseToJsonElement(responseBody).jsonObject
		root["error"]?.let { err ->
			val msg = (err as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: err.toString()
			throw IllegalStateException(msg)
		}
		return when (provider) {
			AiProvider.GEMINI -> {
				val candidates = root["candidates"]?.jsonArray
					?: throw IllegalStateException("Gemini returned no candidates")
				val parts = candidates.firstOrNull()?.jsonObject
					?.get("content")?.jsonObject
					?.get("parts")?.jsonArray
					?: throw IllegalStateException("Gemini candidate has no content parts")
				// Gemini 2.5 thinking models emit parts with {"thought": true, "text": "..."}; skip those.
				parts.mapNotNull { part ->
					val obj = part.jsonObject
					if (obj["thought"]?.jsonPrimitive?.booleanOrNull == true) {
						null
					} else {
						obj["text"]?.jsonPrimitive?.content
					}
				}.joinToString("\n").trim()
			}

			AiProvider.ANTHROPIC -> {
				val content = root["content"]?.jsonArray
					?: throw IllegalStateException("Anthropic returned empty content")
				content.mapNotNull { block ->
					val obj = block.jsonObject
					if (obj["type"]?.jsonPrimitive?.content == "text") {
						obj["text"]?.jsonPrimitive?.content
					} else {
						null
					}
				}.joinToString("\n").trim()
			}

			AiProvider.OPENAI,
			AiProvider.OPENROUTER,
			AiProvider.CUSTOM -> {
				val choices = root["choices"]?.jsonArray
					?: throw IllegalStateException("Provider returned no choices")
				val message = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject
					?: throw IllegalStateException("Choice has no message")
				val contentElement = message["content"]
				when (contentElement) {
					is JsonPrimitive -> contentElement.content.trim()
					is JsonArray -> contentElement.mapNotNull {
						it.jsonObject["text"]?.jsonPrimitive?.content
					}.joinToString("\n").trim()
					else -> throw IllegalStateException("Empty assistant response")
				}
			}
		}
	}

	fun extractJsonBlock(rawText: String): String {
		val trimmed = rawText.trim()
		val fenceMatch = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(trimmed)
		val unfenced = fenceMatch?.groupValues?.getOrNull(1)?.trim() ?: trimmed
		val objStart = unfenced.indexOf('{')
		val arrStart = unfenced.indexOf('[')
		val start = when {
			objStart >= 0 && arrStart >= 0 -> minOf(objStart, arrStart)
			objStart >= 0 -> objStart
			arrStart >= 0 -> arrStart
			else -> return unfenced
		}
		val endChar = if (unfenced[start] == '{') '}' else ']'
		val end = unfenced.lastIndexOf(endChar)
		return if (end > start) unfenced.substring(start, end + 1).trim() else unfenced
	}

	fun parseTranslationPayload(rawText: String, json: Json): PageTranslationPayload {
		val extracted = extractJsonBlock(rawText)
		val element = json.parseToJsonElement(extracted)
		val rawBubbles: List<JsonObject>
		var summary = ""
		when (element) {
			is JsonArray -> {
				rawBubbles = element.mapNotNull { it as? JsonObject }
			}

			is JsonObject -> {
				summary = element["summary"]?.asStringOrNull().orEmpty()
				val arr = element["bubbles"] as? JsonArray
					?: element["translations"] as? JsonArray
					?: element["items"] as? JsonArray
					?: element["dialogues"] as? JsonArray
				rawBubbles = arr?.mapNotNull { it as? JsonObject }.orEmpty()
			}

			else -> {
				rawBubbles = emptyList()
			}
		}
		val bubbles = rawBubbles.mapNotNull(::parseBubbleObject)
		return PageTranslationPayload(bubbles = bubbles, summary = summary)
	}

	private fun parseBubbleObject(obj: JsonObject): TranslatedBubble? {
		val translated = obj.firstString("translated", "translation", "text_translated", "indonesian", "target")
		val original = obj.firstString("original", "source", "src", "text", "raw")
		val speaker = obj.firstString("speaker", "character", "type")
		if (translated.isBlank() && original.isBlank()) return null

		val boxArr = (obj["box_2d"] as? JsonArray) ?: (obj["box"] as? JsonArray) ?: (obj["bbox"] as? JsonArray)
		var fYmin = boxArr?.getOrNull(0)?.asFloatOrNull() ?: obj.firstFloat("ymin", "y1", "top") ?: 0f
		var fXmin = boxArr?.getOrNull(1)?.asFloatOrNull() ?: obj.firstFloat("xmin", "x1", "left") ?: 0f
		var fYmax = boxArr?.getOrNull(2)?.asFloatOrNull() ?: obj.firstFloat("ymax", "y2", "bottom") ?: 0f
		var fXmax = boxArr?.getOrNull(3)?.asFloatOrNull() ?: obj.firstFloat("xmax", "x2", "right") ?: 0f

		// Some OpenAI/Qwen/Claude vision models output 0.0..1.0 normalized floats instead of 0..1000.
		val allNormalized = maxOf(fYmin, fXmin, fYmax, fXmax) <= 1.05f && (fYmax > 0f || fXmax > 0f)
		val scale = if (allNormalized) 1000f else 1f
		fYmin *= scale
		fXmin *= scale
		fYmax *= scale
		fXmax *= scale

		return TranslatedBubble(
			ymin = fYmin.roundToInt().coerceIn(0, 1000),
			xmin = fXmin.roundToInt().coerceIn(0, 1000),
			ymax = fYmax.roundToInt().coerceIn(0, 1000),
			xmax = fXmax.roundToInt().coerceIn(0, 1000),
			original = original,
			translated = translated,
			speaker = speaker,
		)
	}

	private fun JsonObject.firstString(vararg keys: String): String {
		for (k in keys) {
			val v = this[k]?.asStringOrNull()?.trim()
			if (!v.isNullOrEmpty()) return v
		}
		return ""
	}

	private fun JsonObject.firstFloat(vararg keys: String): Float? {
		for (k in keys) {
			val f = this[k]?.asFloatOrNull()
			if (f != null) return f
		}
		return null
	}

	private fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.content

	private fun JsonElement.asFloatOrNull(): Float? {
		val prim = this as? JsonPrimitive ?: return null
		return prim.floatOrNull ?: prim.content.trim().toFloatOrNull()
	}

	fun encodeBase64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

	private fun buildGeminiBody(
		model: String,
		systemPrompt: String,
		userPrompt: String,
		imageBase64: String?,
		mimeType: String,
		expectJson: Boolean,
		maxTokens: Int,
	): String = buildJsonObject {
		if (systemPrompt.isNotBlank()) {
			put(
				"systemInstruction",
				buildJsonObject {
					put(
						"parts",
						buildJsonArray {
							add(buildJsonObject { put("text", systemPrompt) })
						},
					)
				},
			)
		}
		put(
			"contents",
			buildJsonArray {
				add(
					buildJsonObject {
						put("role", "user")
						put(
							"parts",
							buildJsonArray {
								add(buildJsonObject { put("text", userPrompt) })
								if (!imageBase64.isNullOrBlank()) {
									add(
										buildJsonObject {
											put(
												"inlineData",
												buildJsonObject {
													put("mimeType", mimeType)
													put("data", imageBase64)
												},
											)
										},
									)
								}
							},
						)
					},
				)
			},
		)
		put(
			"generationConfig",
			buildJsonObject {
				put("temperature", if (expectJson) 0.2 else 0.5)
				put("maxOutputTokens", maxOf(maxTokens, 4096))
				if (expectJson) {
					put("responseMimeType", "application/json")
				}
				if (model.contains("gemini-2.5-flash", ignoreCase = true)) {
					put("thinkingConfig", buildJsonObject { put("thinkingBudget", 0) })
				}
			},
		)
	}.toString()

	private fun buildOpenAiBody(
		model: String,
		systemPrompt: String,
		userPrompt: String,
		imageBase64: String?,
		mimeType: String,
		expectJson: Boolean,
		maxTokens: Int,
	): String = buildJsonObject {
		put("model", model)
		put("temperature", if (expectJson) 0.2 else 0.5)
		put("max_tokens", maxTokens)
		if (expectJson) {
			put("response_format", buildJsonObject { put("type", "json_object") })
		}
		put(
			"messages",
			buildJsonArray {
				if (systemPrompt.isNotBlank()) {
					add(
						buildJsonObject {
							put("role", "system")
							put("content", systemPrompt)
						},
					)
				}
				add(
					buildJsonObject {
						put("role", "user")
						if (imageBase64.isNullOrBlank()) {
							put("content", userPrompt)
						} else {
							put(
								"content",
								buildJsonArray {
									add(
										buildJsonObject {
											put("type", "text")
											put("text", userPrompt)
										},
									)
									add(
										buildJsonObject {
											put("type", "image_url")
											put(
												"image_url",
												buildJsonObject {
													put("url", "data:$mimeType;base64,$imageBase64")
												},
											)
										},
									)
								},
							)
						}
					},
				)
			},
		)
	}.toString()

	private fun buildAnthropicBody(
		model: String,
		systemPrompt: String,
		userPrompt: String,
		imageBase64: String?,
		mimeType: String,
		maxTokens: Int,
	): String = buildJsonObject {
		put("model", model)
		put("max_tokens", maxTokens)
		if (systemPrompt.isNotBlank()) {
			put("system", systemPrompt)
		}
		put(
			"messages",
			buildJsonArray {
				add(
					buildJsonObject {
						put("role", "user")
						put(
							"content",
							buildJsonArray {
								if (!imageBase64.isNullOrBlank()) {
									add(
										buildJsonObject {
											put("type", "image")
											put(
												"source",
												buildJsonObject {
													put("type", "base64")
													put("media_type", mimeType)
													put("data", imageBase64)
												},
											)
										},
									)
								}
								add(
									buildJsonObject {
										put("type", "text")
										put("text", userPrompt)
									},
								)
							},
						)
					},
				)
			},
		)
	}.toString()
}
