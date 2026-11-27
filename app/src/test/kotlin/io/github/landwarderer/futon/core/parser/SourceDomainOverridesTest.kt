package io.github.landwarderer.futon.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceDomainOverridesTest {

	@Test
	fun ikiruDefaultsAndObsoleteDomains() {
		assertEquals("v1.ikiru.wtf", SourceDomainOverrides.getDefaultDomain("IKIRU", "09.ikiru.wtf"))
		assertTrue(SourceDomainOverrides.isObsolete("IKIRU", "09.ikiru.wtf"))
		assertTrue(SourceDomainOverrides.isObsolete("IKIRU", "11.ikiru.wtf"))
		assertTrue(SourceDomainOverrides.isObsolete("IKIRU", "02.ikiru.wtf"))
		assertFalse(SourceDomainOverrides.isObsolete("IKIRU", "v1.ikiru.wtf"))
		assertFalse(SourceDomainOverrides.isObsolete("IKIRU", "v2.ikiru.wtf"))
	}

	@Test
	fun mergeMirrorsDeduplicatesAndPrioritizesLiveHost() {
		val mirrors = SourceDomainOverrides.getMirrors("IKIRU", arrayOf("09.ikiru.wtf"))
		assertEquals(listOf("v1.ikiru.wtf", "09.ikiru.wtf"), mirrors.toList())
	}

	@Test
	fun normalizeAndValidateDomainInputs() {
		assertEquals("11.ikiru.wtf", SourceDomainOverrides.normalizeDomain("  https://11.ikiru.wtf/manga/test?a=1  "))
		assertEquals("v7.kiryuu.to", SourceDomainOverrides.normalizeDomain("http://V7.Kiryuu.TO/"))
		assertEquals("localhost:8080", SourceDomainOverrides.normalizeDomain("localhost:8080/path"))
		assertTrue(SourceDomainOverrides.isValidDomain("https://11.ikiru.wtf/"))
		assertTrue(SourceDomainOverrides.isValidDomain("11.ikiru.wtf"))
		assertFalse(SourceDomainOverrides.isValidDomain("   "))
	}
}
