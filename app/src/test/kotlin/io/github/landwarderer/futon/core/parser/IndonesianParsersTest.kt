package io.github.landwarderer.futon.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class IndonesianParsersTest {

	@Test
	fun domainOverridesResolveLatestIndonesianDomains() {
		assertEquals("v1.soulscans.asia", SourceDomainOverrides.getDefaultDomain("SOULSCANS", "v1.soulscans.org"))
		assertTrue(SourceDomainOverrides.isObsolete("SOULSCANS", "v1.soulscans.org"))
		assertEquals("ch1.isekaikomik.site", SourceDomainOverrides.getDefaultDomain("MANHWALIST_ORG", "isekaikomik.com"))
		assertTrue(SourceDomainOverrides.isObsolete("MANHWALIST_ORG", "isekaikomik.com"))
		assertEquals("01.sektekomik.id", SourceDomainOverrides.getDefaultDomain("SEKTEKOMIK", "sektekomik.id"))
		assertEquals("m1.manhwalist.my.id", SourceDomainOverrides.getDefaultDomain("KOFISCANS", "isekaikomik.com"))
		assertEquals("02.ngomik.cc", SourceDomainOverrides.getDefaultDomain("NGOMIK", "id.ngomik.cloud"))
		assertEquals("natsu.one", SourceDomainOverrides.getDefaultDomain("NATSU", "natsu.tv"))
		assertEquals("www.lepoytl.my.id", SourceDomainOverrides.getDefaultDomain("LEPOYTL", "www.lepoytl.cloud"))
		assertEquals("01.hwago.com", SourceDomainOverrides.getDefaultDomain("HWAGO", "02.hwago.xyz"))
		assertEquals("ryukomik.com", SourceDomainOverrides.getDefaultDomain("RYUKOMIK", "ryukomik.my.id"))
		assertEquals("softkomik.app", SourceDomainOverrides.getDefaultDomain("SOFTKOMIK", "softkomik.co"))
	}

	@Test
	fun cosmicScansSignedUrlEncodesMaskedPayloadAndHmac() {
		val session = CosmicScansV1Parser.ImageSession(
			sessionId = "sess123",
			signKey = CosmicScansV1Parser.CosmicScansSignedUrl.decodeHex(
				"00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff",
			),
			maskKey = CosmicScansV1Parser.CosmicScansSignedUrl.decodeHex(
				"ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100",
			),
			createdAtMs = 1_000L,
		)
		val url = CosmicScansV1Parser.CosmicScansSignedUrl.buildImageUrl(
			apiUrl = "https://cdncid.csmcscns.id/v1/manga",
			session = session,
			slug = "test-chapter-1",
			index = "0",
			epochMillis = 123456789L,
		)
		assertTrue(url.startsWith("https://cdncid.csmcscns.id/v1/manga/img/r/sess123."))
		val parts = url.substringAfter("sess123.").split('.')
		assertEquals(2, parts.size)
		assertTrue(!parts[0].contains('=') && !parts[1].contains('='))
	}

	@Test
	fun softkomikCryptoJsDecryptsOpenSslSaltedPayload() {
		val passphrase = "nYTInq9MwR4pWa8yeXtu/2iO3t9nGP65WHpWEvqpEdU="
		val plaintext = """{"imgList":["a/b/0.webp","a/b/1.webp"]}"""
		val salt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
		val passBytes = passphrase.toByteArray(StandardCharsets.UTF_8)
		val md5 = MessageDigest.getInstance("MD5")
		val keyIv = ByteArray(48)
		var off = 0
		var prev = ByteArray(0)
		while (off < 48) {
			md5.reset()
			md5.update(prev)
			md5.update(passBytes)
			md5.update(salt)
			prev = md5.digest()
			val copy = minOf(prev.size, 48 - off)
			System.arraycopy(prev, 0, keyIv, off, copy)
			off += copy
		}
		val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
		cipher.init(
			Cipher.ENCRYPT_MODE,
			SecretKeySpec(keyIv.copyOfRange(0, 32), "AES"),
			IvParameterSpec(keyIv.copyOfRange(32, 48)),
		)
		val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
		val saltedPayload = "Salted__".toByteArray(StandardCharsets.US_ASCII) + salt + encrypted
		val b64 = Base64.getEncoder().encodeToString(saltedPayload)

		val decrypted = SoftkomikV2Parser.CryptoJsCodec.decryptAes(b64, passphrase)
		assertEquals(plaintext, decrypted)
	}
}
