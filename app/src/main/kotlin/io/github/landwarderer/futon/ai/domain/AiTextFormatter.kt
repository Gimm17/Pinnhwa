package io.github.landwarderer.futon.ai.domain

import io.github.landwarderer.futon.ai.data.AiPayloadCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object AiTextFormatter {

	private val headingRegex = Regex("(?m)^\\s{0,3}#{1,6}\\s*")
	private val bulletPrefixRegex = Regex("(?m)^\\s*[-*•+]\\s+")
	private val orderedPrefixRegex = Regex("(?m)^\\s*\\d+\\.\\s+")
	private val boldUnderlineRegex = Regex("\\*\\*|__")
	private val inlineItalicRegex = Regex("(?<!\\w)\\*([^\\n*]+?)\\*(?!\\w)")
	private val strayAsteriskRegex = Regex("(?m)^\\s*\\*+\\s*|\\s*\\*+\\s*$")
	private val backtickRegex = Regex("`+")
	private val hrRegex = Regex("(?m)^\\s*([-*_]){3,}\\s*$")
	private val multiNewlinesRegex = Regex("\\n{3,}")

	fun sanitizePlainText(raw: String, stripListMarkers: Boolean = false): String {
		if (raw.isBlank()) return ""
		var text = raw.replace("\r\n", "\n")
		text = hrRegex.replace(text, "")
		text = headingRegex.replace(text, "")
		text = boldUnderlineRegex.replace(text, "")
		text = inlineItalicRegex.replace(text, "$1")
		text = backtickRegex.replace(text, "")
		if (stripListMarkers) {
			text = bulletPrefixRegex.replace(text, "")
			text = orderedPrefixRegex.replace(text, "")
		} else {
			text = bulletPrefixRegex.replace(text, "• ")
		}
		text = strayAsteriskRegex.replace(text, "")
		text = text.replace("*", "")
		text = multiNewlinesRegex.replace(text, "\n\n")
		return text.lines()
			.joinToString("\n") { it.trimEnd() }
			.trim()
	}

	fun parseRecapPayload(rawText: String, json: Json): MangaRecapPayload {
		val extracted = AiPayloadCodec.extractJsonBlock(rawText)
		val root = runCatching { json.parseToJsonElement(extracted) as? JsonObject }.getOrNull()
		if (root == null) {
			return MangaRecapPayload(
				summary = sanitizePlainText(rawText, stripListMarkers = false),
			)
		}

		val summary = sanitizePlainText(
			root.firstString("summary", "recap", "story_summary", "ringkasan"),
		)
		val cliffhanger = sanitizePlainText(
			root.firstString("cliffhanger", "cliffhanger_hook", "current_status", "situasi_terkini", "plot_threads"),
		)

		val rawEvents = (root["key_events"] as? JsonArray)
			?: (root["keyEvents"] as? JsonArray)
			?: (root["plot_points"] as? JsonArray)
			?: (root["highlights"] as? JsonArray)
			?: (root["poin_penting"] as? JsonArray)
		val keyEvents = rawEvents?.mapNotNull { el ->
			val line = (el as? JsonPrimitive)?.content.orEmpty()
			sanitizePlainText(line, stripListMarkers = true).takeIf { it.isNotBlank() }
		}.orEmpty()

		val rawChars = (root["characters"] as? JsonArray)
			?: (root["character_tracker"] as? JsonArray)
			?: (root["karakter"] as? JsonArray)
		val characters = rawChars?.mapNotNull { el ->
			val obj = el as? JsonObject ?: return@mapNotNull null
			val name = sanitizePlainText(obj.firstString("name", "nama"), stripListMarkers = true)
			if (name.isBlank()) return@mapNotNull null
			RecapCharacter(
				name = name,
				role = sanitizePlainText(obj.firstString("role", "peran"), stripListMarkers = true),
				status = sanitizePlainText(obj.firstString("status", "kondisi", "desc"), stripListMarkers = true),
			)
		}.orEmpty()

		return MangaRecapPayload(
			summary = summary,
			keyEvents = keyEvents,
			characters = characters,
			cliffhanger = cliffhanger,
		)
	}

	private fun JsonObject.firstString(vararg keys: String): String {
		for (k in keys) {
			val v = (this[k] as? JsonPrimitive)?.content?.trim()
			if (!v.isNullOrEmpty()) return v
		}
		return ""
	}
}
