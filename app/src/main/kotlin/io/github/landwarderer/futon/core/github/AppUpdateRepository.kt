package io.github.landwarderer.futon.core.github

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.landwarderer.futon.BuildConfig
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.network.BaseHttpClient
import io.github.landwarderer.futon.core.util.ext.printStackTraceDebug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class AppUpdateRepository @Inject constructor(
	@BaseHttpClient private val okHttp: OkHttpClient,
	@ApplicationContext private val context: Context,
) {
	private val repoSlug = context.getString(R.string.github_updates_repo)

	private val changelogUrl = "https://raw.githubusercontent.com/$repoSlug/refs/heads/devel/CHANGELOG.md"
	private val latestReleaseUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
	private val releasesListUrl = "https://api.github.com/repos/$repoSlug/releases?per_page=5"

	suspend fun fetchChangelog(): String? = withContext(Dispatchers.IO) {
		runCatchingCancellable {
			val request = Request.Builder()
				.get()
				.url(changelogUrl)
				.build()
			okHttp.newCall(request).await().use { it.body?.string() }
		}.onFailure {
			it.printStackTraceDebug("AppUpdateRepository::fetchChangelog")
		}.getOrNull()
	}

	suspend fun fetchUpdate(): AppVersion? = withContext(Dispatchers.IO) {
		val currentVersion = VersionId(BuildConfig.VERSION_NAME)
		val latestJson = requestGithubJson(latestReleaseUrl)
		val candidate = if (latestJson != null) {
			parseReleaseJson(latestJson, BuildConfig.DEBUG)
		} else {
			val listJson = requestGithubJson(releasesListUrl)
			listJson?.let { parseReleasesArrayJson(it, BuildConfig.DEBUG) }
		} ?: return@withContext null

		if (candidate.apkUrl.isNotBlank() && candidate.versionId > currentVersion) {
			candidate
		} else {
			null
		}
	}

	suspend fun fetchUpdateOrThrow(): AppVersion? = withContext(Dispatchers.IO) {
		val currentVersion = VersionId(BuildConfig.VERSION_NAME)
		val response = executeGithubRequest(latestReleaseUrl)
		val candidate = response.use { res ->
			when {
				res.isSuccessful -> {
					val body = res.body?.string().orEmpty()
					parseReleaseJson(body, BuildConfig.DEBUG)
				}

				res.code == 404 -> {
					executeGithubRequest(releasesListUrl).use { listRes ->
						if (!listRes.isSuccessful) {
							if (listRes.code == 404) return@use null
							throw IOException("GitHub API HTTP ${listRes.code}")
						}
						val body = listRes.body?.string().orEmpty()
						parseReleasesArrayJson(body, BuildConfig.DEBUG)
					}
				}

				else -> throw IOException("GitHub API HTTP ${res.code}")
			}
		} ?: return@withContext null

		if (candidate.apkUrl.isNotBlank() && candidate.versionId > currentVersion) {
			candidate
		} else {
			null
		}
	}

	suspend fun downloadApk(
		version: AppVersion,
		onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
	): File = withContext(Dispatchers.IO) {
		val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
		updatesDir.listFiles()?.forEach { oldFile ->
			if (oldFile.isFile && oldFile.name.endsWith(".apk", ignoreCase = true)) {
				oldFile.delete()
			}
		}
		val safeVersion = version.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
		val targetFile = File(updatesDir, "Pinnhwa-$safeVersion.apk")

		val request = Request.Builder()
			.get()
			.url(version.apkUrl)
			.header("User-Agent", "Pinnhwa/${BuildConfig.VERSION_NAME}")
			.build()

		try {
			okHttp.newCall(request).await().use { response ->
				if (!response.isSuccessful) {
					throw IOException("Download failed with HTTP ${response.code}")
				}
				val body = response.body ?: throw IOException("Empty APK response body")
				val totalBytes = body.contentLength().takeIf { it > 0L } ?: version.apkSize
				val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
				var bytesReadTotal = 0L
				var lastReportedBytes = 0L

				onProgress(0L, totalBytes)
				body.byteStream().use { input ->
					targetFile.outputStream().use { output ->
						while (true) {
							coroutineContext.ensureActive()
							val read = input.read(buffer)
							if (read < 0) break
							output.write(buffer, 0, read)
							bytesReadTotal += read
							if (bytesReadTotal - lastReportedBytes >= PROGRESS_STEP_BYTES) {
								lastReportedBytes = bytesReadTotal
								onProgress(bytesReadTotal, totalBytes)
							}
						}
					}
				}
				onProgress(bytesReadTotal, totalBytes)
			}
			targetFile
		} catch (e: Throwable) {
			targetFile.delete()
			throw e
		}
	}

	fun createInstallIntent(apkFile: File): Intent {
		val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", apkFile)
		return Intent(Intent.ACTION_VIEW).apply {
			setDataAndType(uri, "application/vnd.android.package-archive")
			addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
			putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
		}
	}

	private suspend fun requestGithubJson(url: String): String? = runCatchingCancellable {
		executeGithubRequest(url).use { res ->
			if (!res.isSuccessful) return@runCatchingCancellable null
			res.body?.string()
		}
	}.onFailure {
		it.printStackTraceDebug("AppUpdateRepository::requestGithubJson")
	}.getOrNull()

	private suspend fun executeGithubRequest(url: String) = okHttp.newCall(
		Request.Builder()
			.get()
			.url(url)
			.header("Accept", "application/vnd.github+json")
			.header("User-Agent", "Pinnhwa/${BuildConfig.VERSION_NAME}")
			.build(),
	).await()

	internal companion object {

		private const val DOWNLOAD_BUFFER_SIZE = 16 * 1024
		private const val PROGRESS_STEP_BYTES = 64 * 1024L

		private data class ApkAsset(
			val nameLower: String,
			val size: Long,
			val url: String,
		)

		fun parseReleasesArrayJson(jsonText: String, isDebugBuild: Boolean): AppVersion? {
			if (jsonText.isBlank()) return null
			val array = runCatching { JSONArray(jsonText) }.getOrNull() ?: return null
			for (i in 0 until array.length()) {
				val obj = array.optJSONObject(i) ?: continue
				val parsed = parseReleaseObject(obj, isDebugBuild)
				if (parsed != null) return parsed
			}
			return null
		}

		fun parseReleaseJson(jsonText: String, isDebugBuild: Boolean): AppVersion? {
			if (jsonText.isBlank()) return null
			val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
			return parseReleaseObject(obj, isDebugBuild)
		}

		private fun parseReleaseObject(obj: JSONObject, isDebugBuild: Boolean): AppVersion? {
			if (obj.optBoolean("draft", false)) return null
			val tagName = obj.optString("tag_name").trim()
			val cleanVersion = tagName.removePrefix("v").removePrefix("V").trim()
			if (cleanVersion.isEmpty()) return null

			val assetsJson = obj.optJSONArray("assets") ?: return null
			val apkAssets = ArrayList<ApkAsset>(assetsJson.length())
			for (i in 0 until assetsJson.length()) {
				val assetObj = assetsJson.optJSONObject(i) ?: continue
				val assetName = assetObj.optString("name").trim()
				val downloadUrl = assetObj.optString("browser_download_url").trim()
				if (assetName.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotEmpty()) {
					apkAssets.add(
						ApkAsset(
							nameLower = assetName.lowercase(Locale.ROOT),
							size = assetObj.optLong("size", 0L).coerceAtLeast(0L),
							url = downloadUrl,
						),
					)
				}
			}
			if (apkAssets.isEmpty()) return null

			val chosen = if (isDebugBuild) {
				apkAssets.firstOrNull { "debug" in it.nameLower }
					?: apkAssets.firstOrNull { "nightly" !in it.nameLower }
					?: apkAssets.first()
			} else {
				apkAssets.firstOrNull { "debug" !in it.nameLower && "nightly" !in it.nameLower }
					?: apkAssets.firstOrNull { "debug" !in it.nameLower }
					?: return null
			}

			return AppVersion(
				id = obj.optLong("id", 0L),
				name = cleanVersion,
				url = obj.optString("html_url").trim(),
				apkSize = chosen.size,
				apkUrl = chosen.url,
				description = obj.optString("body").trim(),
			)
		}
	}
}
