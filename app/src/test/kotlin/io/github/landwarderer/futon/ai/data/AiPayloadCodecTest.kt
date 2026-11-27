package io.github.landwarderer.futon.ai.data

import io.github.landwarderer.futon.ai.domain.AiProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPayloadCodecTest {

	private val json = Json {
		ignoreUnknownKeys = true
		explicitNulls = false
	}

	@Test
	fun testBuildEndpointUrls() {
		assertEquals(
			"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=k1",
			AiPayloadCodec.buildEndpointUrl(
				AiProvider.GEMINI,
				AiProvider.GEMINI.defaultBaseUrl,
				"gemini-2.5-flash",
				"k1",
			),
		)
		assertEquals(
			"https://openrouter.ai/api/v1/chat/completions",
			AiPayloadCodec.buildEndpointUrl(
				AiProvider.OPENROUTER,
				AiProvider.OPENROUTER.defaultBaseUrl,
				"google/gemini-2.5-flash",
				"k2",
			),
		)
		assertEquals(
			"https://api.anthropic.com/v1/messages",
			AiPayloadCodec.buildEndpointUrl(
				AiProvider.ANTHROPIC,
				AiProvider.ANTHROPIC.defaultBaseUrl,
				"claude-3-5-haiku-latest",
				"k3",
			),
		)
	}

	@Test
	fun testExtractResponsesAcrossProviders() {
		val geminiJson = """{"candidates":[{"content":{"parts":[{"text":"Pinnhwa AI ready"}]}}]}"""
		assertEquals(
			"Pinnhwa AI ready",
			AiPayloadCodec.extractTextFromResponse(AiProvider.GEMINI, geminiJson, json),
		)

		val openAiJson = """{"choices":[{"message":{"content":"{\"summary\":\"ok\"}"}}]}"""
		assertEquals(
			"{\"summary\":\"ok\"}",
			AiPayloadCodec.extractTextFromResponse(AiProvider.OPENAI, openAiJson, json),
		)

		val anthropicJson = """{"content":[{"type":"text","text":"Recap ready"}]}"""
		assertEquals(
			"Recap ready",
			AiPayloadCodec.extractTextFromResponse(AiProvider.ANTHROPIC, anthropicJson, json),
		)
	}

	@Test
	fun testBuildVisionPayloadForGeminiAndOpenAi() {
		val geminiBody = AiPayloadCodec.buildRequestBody(
			provider = AiProvider.GEMINI,
			model = "gemini-2.5-flash",
			systemPrompt = "sys",
			userPrompt = "translate",
			imageBase64 = "QUJD",
			mimeType = "image/jpeg",
			expectJson = true,
		)
		val geminiObj = json.parseToJsonElement(geminiBody).jsonObject
		val parts = geminiObj["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
		assertEquals(2, parts.size)
		assertEquals("QUJD", parts[1].jsonObject["inlineData"]!!.jsonObject["data"]!!.jsonPrimitive.content)

		val openAiBody = AiPayloadCodec.buildRequestBody(
			provider = AiProvider.OPENAI,
			model = "gpt-4o-mini",
			systemPrompt = "sys",
			userPrompt = "translate",
			imageBase64 = "QUJD",
			mimeType = "image/jpeg",
			expectJson = true,
		)
		val openAiObj = json.parseToJsonElement(openAiBody).jsonObject
		val userContent = openAiObj["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
		assertTrue(userContent[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content.contains("QUJD"))
	}

	@Test
	fun testExtractJsonBlockStripsMarkdownFences() {
		val raw = """
			Here is the result:
			```json
			{"bubbles": [{"translated": "Halo dunia"}]}
			```
		""".trimIndent()
		assertEquals(
			"""{"bubbles": [{"translated": "Halo dunia"}]}""",
			AiPayloadCodec.extractJsonBlock(raw),
		)
	}

	@Test
	fun testGeminiSkipsThoughtParts() {
		val geminiThoughtJson = """
			{
			  "candidates": [{
			    "content": {
			      "parts": [
			        {"thought": true, "text": "Let me inspect {box} first..."},
			        {"text": "{\"bubbles\":[{\"ymin\":100,\"xmin\":200,\"ymax\":300,\"xmax\":600,\"original\":\"Hello\",\"translated\":\"Halo\"}]}"}
			      ]
			    }
			  }]
			}
		""".trimIndent()
		val extracted = AiPayloadCodec.extractTextFromResponse(AiProvider.GEMINI, geminiThoughtJson, json)
		val parsed = AiPayloadCodec.parseTranslationPayload(extracted, json)
		assertEquals(1, parsed.bubbles.size)
		assertEquals("Halo", parsed.bubbles.first().translated)
		assertEquals(100, parsed.bubbles.first().ymin)
	}

	@Test
	fun testTolerantTranslationParserHandlesFloatsNormalizedAndBox2d() {
		val mixedJson = """
			```json
			[
			  {"box_2d": [0.12, 0.35, 0.28, 0.72], "source": "WHAT WOULD YOU LIKE TO DRINK?", "translation": "Kamu mau minum apa?"},
			  {"ymin": 640.5, "xmin": "410", "ymax": 760.2, "xmax": 690.0, "original": "OH, YES PLEASE.", "translated": "Oh, ya tolong."}
			]
			```
		""".trimIndent()
		val payload = AiPayloadCodec.parseTranslationPayload(mixedJson, json)
		assertEquals(2, payload.bubbles.size)
		assertEquals(120, payload.bubbles[0].ymin)
		assertEquals(720, payload.bubbles[0].xmax)
		assertEquals("Kamu mau minum apa?", payload.bubbles[0].translated)
		assertEquals(641, payload.bubbles[1].ymin)
		assertEquals(410, payload.bubbles[1].xmin)
		assertEquals("Oh, ya tolong.", payload.bubbles[1].translated)
	}
}
