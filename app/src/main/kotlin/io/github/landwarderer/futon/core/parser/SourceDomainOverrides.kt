package io.github.landwarderer.futon.core.parser

import okhttp3.HttpUrl
import java.util.Locale

/**
 * Local domain overrides for built-in parser sources whose upstream domains in `kotatsu-parsers-redo`
 * have rotated or expired. Preserves user-entered custom domains unless they match a known dead host.
 */
object SourceDomainOverrides {

	data class Override(
		val defaultDomain: String,
		val mirrors: Array<String>,
		val obsoleteDomains: Set<String> = emptySet(),
	)

	private val overrides: Map<String, Override> = mapOf(
		"IKIRU" to Override(
			defaultDomain = "v1.ikiru.wtf",
			mirrors = arrayOf("v1.ikiru.wtf"),
			obsoleteDomains = setOf(
				"02.ikiru.wtf",
				"03.ikiru.wtf",
				"04.ikiru.wtf",
				"05.ikiru.wtf",
				"06.ikiru.wtf",
				"07.ikiru.wtf",
				"08.ikiru.wtf",
				"09.ikiru.wtf",
				"10.ikiru.wtf",
				"11.ikiru.wtf",
			),
		),
		"KIRYUU" to Override(
			defaultDomain = "v7.kiryuu.to",
			mirrors = arrayOf("v7.kiryuu.to", "v6.kiryuu.to"),
			obsoleteDomains = setOf("v6.kiryuu.to", "v5.kiryuu.to", "kiryuu.id"),
		),
		"SHINIGAMI" to Override(
			defaultDomain = "shinigami.to",
			mirrors = arrayOf("shinigami.to", "id.shinigami.asia"),
			obsoleteDomains = setOf("id.shinigami.asia", "shinigami.id"),
		),
		"COSMIC_SCANS" to Override(
			defaultDomain = "04.cosmicscans.to",
			mirrors = arrayOf("04.cosmicscans.to", "02.cosmicscans.to", "01.cosmicscans.to"),
			obsoleteDomains = setOf("01.cosmicscans.to", "02.cosmicscans.to", "03.cosmicscans.to"),
		),
		"KOMIKLOKAL" to Override(
			defaultDomain = "komikmu.top",
			mirrors = arrayOf("komikmu.top"),
		),
		"KLIKMANGA" to Override(
			defaultDomain = "klikmanga.org",
			mirrors = arrayOf("klikmanga.org"),
		),
		"VORATOON" to Override(
			defaultDomain = "voratoon.co",
			mirrors = arrayOf("voratoon.co"),
			obsoleteDomains = setOf("voratoon.id", "voratoon.com"),
		),
		"WESTMANGA" to Override(
			defaultDomain = "v1.westmanga.my",
			mirrors = arrayOf("v1.westmanga.my", "v1.westmanga.top"),
			obsoleteDomains = setOf("westmanga.info", "westmanga.fun"),
		),
		"SOULSCANS" to Override(
			defaultDomain = "v1.soulscans.asia",
			mirrors = arrayOf("v1.soulscans.asia"),
			obsoleteDomains = setOf("v1.soulscans.org", "soulscans.org", "soulscans.my.id"),
		),
		"MANHWALIST_ORG" to Override(
			defaultDomain = "ch1.isekaikomik.site",
			mirrors = arrayOf("ch1.isekaikomik.site"),
			obsoleteDomains = setOf("isekaikomik.com", "manhwalist.org"),
		),
		"SEKTEKOMIK" to Override(
			defaultDomain = "01.sektekomik.id",
			mirrors = arrayOf("01.sektekomik.id", "sektekomik.id"),
		),
		"KOFISCANS" to Override(
			defaultDomain = "m1.manhwalist.my.id",
			mirrors = arrayOf("m1.manhwalist.my.id"),
			obsoleteDomains = setOf("isekaikomik.com", "kofiscans.com"),
		),
		"NGOMIK" to Override(
			defaultDomain = "02.ngomik.cc",
			mirrors = arrayOf("02.ngomik.cc"),
			obsoleteDomains = setOf("id.ngomik.cloud", "ngomik.net"),
		),
		"NATSU" to Override(
			defaultDomain = "natsu.one",
			mirrors = arrayOf("natsu.one"),
			obsoleteDomains = setOf("natsu.tv"),
		),
		"LEPOYTL" to Override(
			defaultDomain = "www.lepoytl.my.id",
			mirrors = arrayOf("www.lepoytl.my.id"),
			obsoleteDomains = setOf("www.lepoytl.cloud"),
		),
		"HWAGO" to Override(
			defaultDomain = "01.hwago.com",
			mirrors = arrayOf("01.hwago.com"),
			obsoleteDomains = setOf("02.hwago.xyz", "01.hwago.xyz"),
		),
		"RYUKOMIK" to Override(
			defaultDomain = "ryukomik.com",
			mirrors = arrayOf("ryukomik.com"),
			obsoleteDomains = setOf("ryukomik.my.id"),
		),
		"SOFTKOMIK" to Override(
			defaultDomain = "softkomik.app",
			mirrors = arrayOf("softkomik.app"),
			obsoleteDomains = setOf("softkomik.co", "softkomik.online"),
		),
	)

	fun forSource(sourceName: String): Override? = overrides[sourceName]

	fun getDefaultDomain(sourceName: String, fallback: String): String {
		return overrides[sourceName]?.defaultDomain ?: fallback
	}

	fun getMirrors(sourceName: String, presetValues: Array<out String>): Array<out String> {
		val override = overrides[sourceName] ?: return presetValues
		val merged = LinkedHashSet<String>(override.mirrors.size + presetValues.size)
		merged.addAll(override.mirrors)
		merged.addAll(presetValues)
		return merged.toTypedArray()
	}

	fun isObsolete(sourceName: String, domain: String): Boolean {
		val normalized = normalizeDomain(domain)
		return overrides[sourceName]?.obsoleteDomains?.contains(normalized) == true
	}

	/**
	 * Strips URL scheme (`http://`, `https://`), path/query/fragment, and surrounding whitespace
	 * so pasted URLs like `https://11.ikiru.wtf/` normalize cleanly to `11.ikiru.wtf`.
	 */
	fun normalizeDomain(raw: String): String {
		var value = raw.trim()
		if (value.isEmpty()) return ""
		value = value.removePrefix("https://")
			.removePrefix("http://")
			.removePrefix("//")
		val slashIndex = value.indexOfAny(charArrayOf('/', '?', '#'))
		if (slashIndex >= 0) {
			value = value.substring(0, slashIndex)
		}
		return value.trim().lowercase(Locale.ROOT)
	}

	fun isValidDomain(value: String): Boolean {
		val normalized = normalizeDomain(value)
		if (normalized.isEmpty()) return false
		return runCatching {
			val parts = normalized.split(':')
			require(parts.size <= 2)
			val builder = HttpUrl.Builder().scheme("https").host(parts[0])
			if (parts.size == 2) {
				builder.port(parts[1].toInt())
			}
		}.isSuccess
	}
}
