package io.github.landwarderer.futon.ai.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.landwarderer.futon.ai.data.AiClientService
import io.github.landwarderer.futon.ai.data.AiPayloadCodec
import io.github.landwarderer.futon.ai.data.db.AiPageTranslationEntity
import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.util.ext.isZipUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

@Singleton
class AiTranslatePageUseCase @Inject constructor(
	@ApplicationContext private val context: Context,
	private val db: MangaDatabase,
	private val settings: AppSettings,
	private val aiClientService: AiClientService,
) {

	data class PreparedImage(
		val bytes: ByteArray,
		val width: Int,
		val height: Int,
	)

	suspend fun getCachedTranslation(cacheKey: Long): PageTranslationResult? = withContext(Dispatchers.IO) {
		val targetLang = settings.aiTargetLanguage
		val cached = db.getAiCacheDao().getPageTranslation(cacheKey, targetLang) ?: return@withContext null
		val bubbles = parseBubbles(cached.bubblesJson)
		if (bubbles.isEmpty()) {
			return@withContext null
		}
		PageTranslationResult(
			pageId = cacheKey,
			targetLanguage = targetLang,
			bubbles = bubbles,
			fullTranscript = cached.fullTranscript,
			fromCache = true,
		)
	}

	fun encodeViewportBitmap(bitmap: Bitmap): ByteArray {
		val maxDim = max(bitmap.width, bitmap.height)
		val target = if (maxDim > MAX_VISION_DIMENSION) {
			val scale = MAX_VISION_DIMENSION.toFloat() / maxDim.toFloat()
			val dstW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
			val dstH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
			Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
		} else {
			bitmap
		}
		return try {
			ByteArrayOutputStream().use { out ->
				target.compress(Bitmap.CompressFormat.JPEG, 88, out)
				out.toByteArray()
			}
		} finally {
			if (target !== bitmap) {
				target.recycle()
			}
		}
	}

	suspend fun translateJpegBytes(
		mangaId: Long,
		chapterId: Long,
		pageId: Long,
		pageUrl: String,
		jpegBytes: ByteArray,
		forceRefresh: Boolean = false,
	): PageTranslationResult = withContext(Dispatchers.IO) {
		val crc = CRC32().apply { update(jpegBytes) }.value
		val cacheKey = pageId xor crc
		val targetLang = settings.aiTargetLanguage
		val dao = db.getAiCacheDao()

		if (!forceRefresh) {
			dao.getPageTranslation(cacheKey, targetLang)?.let { cached ->
				val bubbles = parseBubbles(cached.bubblesJson)
				if (bubbles.isNotEmpty()) {
					return@withContext PageTranslationResult(
						pageId = cacheKey,
						targetLanguage = targetLang,
						bubbles = bubbles,
						fullTranscript = cached.fullTranscript,
						fromCache = true,
					)
				}
			}
		}

		translateImageBytesInternal(
			cacheKey = cacheKey,
			mangaId = mangaId,
			chapterId = chapterId,
			pageUrl = pageUrl,
			imageBytes = jpegBytes,
		)
	}

	suspend fun translatePage(
		mangaId: Long,
		chapterId: Long,
		pageId: Long,
		pageUrl: String,
		imageUri: Uri,
		forceRefresh: Boolean = false,
	): PageTranslationResult = withContext(Dispatchers.IO) {
		val targetLang = settings.aiTargetLanguage
		val dao = db.getAiCacheDao()
		if (!forceRefresh) {
			dao.getPageTranslation(pageId, targetLang)?.let { cached ->
				val bubbles = parseBubbles(cached.bubblesJson)
				if (bubbles.isNotEmpty()) {
					return@withContext PageTranslationResult(
						pageId = pageId,
						targetLanguage = targetLang,
						bubbles = bubbles,
						fullTranscript = cached.fullTranscript,
						fromCache = true,
					)
				}
			}
		}

		val prepared = encodePageForVision(imageUri)
		translateImageBytesInternal(
			cacheKey = pageId,
			mangaId = mangaId,
			chapterId = chapterId,
			pageUrl = pageUrl,
			imageBytes = prepared.bytes,
		)
	}

	private suspend fun translateImageBytesInternal(
		cacheKey: Long,
		mangaId: Long,
		chapterId: Long,
		pageUrl: String,
		imageBytes: ByteArray,
	): PageTranslationResult {
		val targetLang = settings.aiTargetLanguage
		val systemPrompt = """
			You are an expert manga and manhwa translator.
			Look carefully at EVERY speech bubble, narration box, thought bubble, and prominent SFX/sign text visible in the image (English, Korean, Japanese, or Chinese).
			Translate all visible dialogue into natural $targetLang and return ONLY valid JSON matching this schema:
			{
			  "bubbles": [
			    {
			      "ymin": 120,
			      "xmin": 350,
			      "ymax": 310,
			      "xmax": 690,
			      "original": "WHAT WOULD YOU LIKE TO DRINK?",
			      "translated": "Kamu mau minum apa?",
			      "speaker": ""
			    }
			  ],
			  "summary": "short overview"
			}
			Coordinates ymin, xmin, ymax, xmax MUST be integers in 0..1000 relative to the image height and width.
			If there is genuinely no text anywhere in the image, return {"bubbles":[],"summary":""}.
		""".trimIndent()
		val userPrompt = "Detect and translate all visible speech bubbles and text in this comic image into $targetLang."

		val rawJson = aiClientService.generateVision(
			systemPrompt = systemPrompt,
			userPrompt = userPrompt,
			imageBytes = imageBytes,
			mimeType = "image/jpeg",
			expectJson = true,
			maxTokens = 4096,
		)

		val payload = runCatchingCancellable {
			AiPayloadCodec.parseTranslationPayload(rawJson, aiClientService.json)
		}.getOrElse {
			PageTranslationPayload(bubbles = emptyList(), summary = "")
		}

		val cleanBubbles = payload.bubbles.filter { it.translated.isNotBlank() || it.original.isNotBlank() }
		val transcript = cleanBubbles.mapIndexed { idx, bubble ->
			val header = if (bubble.speaker.isNotBlank()) "[${bubble.speaker}] " else ""
			val text = bubble.translated.ifBlank { bubble.original }
			"${idx + 1}. $header$text"
		}.joinToString("\n")

		// Never persist empty/failed 0-bubble responses into cache so users aren't stuck on stale empty results.
		if (cleanBubbles.isNotEmpty()) {
			val bubblesJson = aiClientService.json.encodeToString(cleanBubbles)
			db.getAiCacheDao().upsertPageTranslation(
				AiPageTranslationEntity(
					pageId = cacheKey,
					targetLang = targetLang,
					mangaId = mangaId,
					chapterId = chapterId,
					pageUrl = pageUrl,
					bubblesJson = bubblesJson,
					fullTranscript = transcript,
					updatedAt = System.currentTimeMillis(),
				),
			)
		}

		return PageTranslationResult(
			pageId = cacheKey,
			targetLanguage = targetLang,
			bubbles = cleanBubbles,
			fullTranscript = transcript,
			fromCache = false,
		)
	}

	suspend fun readImageDimensions(uri: Uri): Pair<Int, Int>? = withContext(Dispatchers.IO) {
		runCatchingCancellable {
			val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
			openUriStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
			if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
		}.getOrNull()
	}

	private fun parseBubbles(jsonString: String): List<TranslatedBubble> {
		return runCatching {
			aiClientService.json.decodeFromString<List<TranslatedBubble>>(jsonString)
		}.getOrDefault(emptyList())
	}

	private fun encodePageForVision(uri: Uri): PreparedImage {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		openUriStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
		val rawW = bounds.outWidth.coerceAtLeast(1)
		val rawH = bounds.outHeight.coerceAtLeast(1)
		var sampleSize = 1
		// Keep width crisp (>= 720px) even on tall vertical Webtoon strips so text stays legible.
		while (rawW / sampleSize > MAX_FALLBACK_WIDTH && rawH / sampleSize > MAX_FALLBACK_HEIGHT) {
			sampleSize *= 2
		}
		val decodeOpts = BitmapFactory.Options().apply {
			inSampleSize = sampleSize
			inPreferredConfig = Bitmap.Config.RGB_565
		}
		val decoded = openUriStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
			?: throw IllegalStateException("Unable to read page image for AI translation")
		return try {
			val out = ByteArrayOutputStream()
			decoded.compress(Bitmap.CompressFormat.JPEG, 86, out)
			PreparedImage(
				bytes = out.toByteArray(),
				width = rawW,
				height = rawH,
			)
		} finally {
			decoded.recycle()
		}
	}

	private fun openUriStream(uri: Uri) = when {
		uri.isZipUri() -> {
			val zip = ZipFile(uri.schemeSpecificPart)
			val entry = zip.getEntry(uri.fragment)
			zip.getInputStream(entry)
		}

		uri.scheme == "file" || uri.scheme.isNullOrEmpty() -> {
			val path = uri.path ?: uri.toString()
			java.io.File(path).inputStream()
		}

		else -> context.contentResolver.openInputStream(uri)
			?: context.contentResolver.openInputStream(uri.toString().toUri())
	}

	companion object {
		private const val MAX_VISION_DIMENSION = 1600
		private const val MAX_FALLBACK_WIDTH = 1400
		private const val MAX_FALLBACK_HEIGHT = 3600
	}
}
