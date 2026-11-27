package io.github.landwarderer.futon.ai.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AiTextFormatterTest {

	private val json = Json {
		ignoreUnknownKeys = true
		explicitNulls = false
	}

	@Test
	fun testSanitizePlainTextRemovesMarkdownSymbols() {
		val dirty = """
			### Ringkasan Cerita
			**Sung Jin-Woo** memasuki **Double Dungeon** bersama *Hunter* lain.
			* Ia nyaris tewas di altar.
			`System` memilihnya menjadi Player!
			---
		""".trimIndent()
		val clean = AiTextFormatter.sanitizePlainText(dirty)
		assertFalse(clean.contains("**"))
		assertFalse(clean.contains("###"))
		assertFalse(clean.contains("`"))
		assertFalse(clean.contains("---"))
		assertFalse(clean.contains("*"))
	}

	@Test
	fun testParseRecapPayloadExtractsAndCleansStructuredFields() {
		val raw = """
			```json
			{
			  "summary": "**Protagonis** memulai petualangan barunya.\n\nIa menemukan *relik* kuno.",
			  "key_events": [
			    "- Mengalahkan **Boss** pertama di menara.",
			    "2. Membentuk aliansi dengan guild lokal."
			  ],
			  "characters": [
			    {"name": "**Jin-Woo**", "role": "Protagonis", "status": "Baru bangkit sebagai *Necromancer*."}
			  ],
			  "cliffhanger": "**Ancaman baru** muncul di lantai berikutnya."
			}
			```
		""".trimIndent()
		val payload = AiTextFormatter.parseRecapPayload(raw, json)
		assertEquals("Protagonis memulai petualangan barunya.\n\nIa menemukan relik kuno.", payload.summary)
		assertEquals(listOf("Mengalahkan Boss pertama di menara.", "Membentuk aliansi dengan guild lokal."), payload.keyEvents)
		assertEquals(1, payload.characters.size)
		assertEquals("Jin-Woo", payload.characters[0].name)
		assertEquals("Baru bangkit sebagai Necromancer.", payload.characters[0].status)
		assertEquals("Ancaman baru muncul di lantai berikutnya.", payload.cliffhanger)
	}
}
