package io.github.landwarderer.futon.core.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateRepositoryTest {

	@Test
	fun parseReleaseSelectsReleaseApkOverDebugWhenReleaseBuild() {
		val json = """
			{
			  "id": 42,
			  "tag_name": "v9.9.2",
			  "draft": false,
			  "html_url": "https://github.com/Gimm17/Pinnhwa/releases/tag/v9.9.2",
			  "body": "Bug fixes and improvements",
			  "assets": [
			    {
			      "name": "Pinnhwa-v9.9.2-debug.apk",
			      "size": 55000000,
			      "browser_download_url": "https://github.com/Gimm17/Pinnhwa/releases/download/v9.9.2/Pinnhwa-v9.9.2-debug.apk"
			    },
			    {
			      "name": "Pinnhwa-v9.9.2-release.apk",
			      "size": 34000000,
			      "browser_download_url": "https://github.com/Gimm17/Pinnhwa/releases/download/v9.9.2/Pinnhwa-v9.9.2-release.apk"
			    }
			  ]
			}
		""".trimIndent()

		val parsed = AppUpdateRepository.parseReleaseJson(json, isDebugBuild = false)
		assertNotNull(parsed)
		assertEquals("9.9.2", parsed?.name)
		assertEquals(34000000L, parsed?.apkSize)
		assertEquals(
			"https://github.com/Gimm17/Pinnhwa/releases/download/v9.9.2/Pinnhwa-v9.9.2-release.apk",
			parsed?.apkUrl,
		)
	}

	@Test
	fun parseReleaseFallsBackToReleaseApkInDebugIfOnlyReleaseAssetExists() {
		val json = """
			{
			  "id": 43,
			  "tag_name": "v9.9.1",
			  "draft": false,
			  "html_url": "https://github.com/Gimm17/Pinnhwa/releases/tag/v9.9.1",
			  "body": "",
			  "assets": [
			    {
			      "name": "Pinnhwa-v9.9.1-release.apk",
			      "size": 32000000,
			      "browser_download_url": "https://github.com/Gimm17/Pinnhwa/releases/download/v9.9.1/Pinnhwa-v9.9.1-release.apk"
			    }
			  ]
			}
		""".trimIndent()

		val parsed = AppUpdateRepository.parseReleaseJson(json, isDebugBuild = true)
		assertNotNull(parsed)
		assertEquals("9.9.1", parsed?.name)
		assertEquals(
			"https://github.com/Gimm17/Pinnhwa/releases/download/v9.9.1/Pinnhwa-v9.9.1-release.apk",
			parsed?.apkUrl,
		)
	}

	@Test
	fun parseReleaseReturnsNullForDraftOrNoApkAssets() {
		val draftJson = """
			{
			  "id": 44,
			  "tag_name": "v9.9.2",
			  "draft": true,
			  "assets": [
			    {"name": "Pinnhwa-v9.9.2-release.apk", "size": 100, "browser_download_url": "https://example.com/a.apk"}
			  ]
			}
		""".trimIndent()
		assertNull(AppUpdateRepository.parseReleaseJson(draftJson, isDebugBuild = false))

		val noApkJson = """
			{
			  "id": 45,
			  "tag_name": "v9.9.2",
			  "draft": false,
			  "assets": [
			    {"name": "checksums.txt", "size": 100, "browser_download_url": "https://example.com/checksums.txt"}
			  ]
			}
		""".trimIndent()
		assertNull(AppUpdateRepository.parseReleaseJson(noApkJson, isDebugBuild = false))
	}
}
