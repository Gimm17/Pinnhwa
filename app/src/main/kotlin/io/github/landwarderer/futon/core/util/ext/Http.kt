package io.github.landwarderer.futon.core.util.ext

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.IOException
import org.json.JSONObject
import org.jsoup.HttpStatusException
import java.net.HttpURLConnection

private val TYPE_JSON = "application/json".toMediaType()
private val TRANSIENT_SERVER_ERROR_CODES = intArrayOf(502, 503, 504, 520, 521, 522, 524)

fun JSONObject.toRequestBody() = toString().toRequestBody(TYPE_JSON)

fun Response.parseJsonOrNull(): JSONObject? {
	return try {
		when {
			!isSuccessful -> throw IOException(body?.string())
			code == HttpURLConnection.HTTP_NO_CONTENT -> null
			else -> JSONObject(body?.string() ?: return null)
		}
	} finally {
		closeQuietly()
	}
}

fun Response.ensureSuccess() = apply {
	if (!isSuccessful || code == HttpURLConnection.HTTP_NO_CONTENT) {
		closeQuietly()
		throw HttpStatusException(message, code, request.url.toString())
	}
}

fun String.sanitizeHeaderValue(): String {
	return if (all(Char::isValidForHeaderValue)) {
		this // fast path
	} else {
		filter(Char::isValidForHeaderValue)
	}
}

private fun Char.isValidForHeaderValue(): Boolean {
	// from okhttp3.Headers$Companion.checkValue
	return this == '\t' || this in '\u0020'..'\u007e'
}

fun Throwable.findTransientServerErrorCode(): Int? =
	generateSequence(this) { it.cause?.takeIf { c -> c !== it } }
		.take(16)
		.mapNotNull { e ->
			when (e) {
				is HttpStatusException -> e.statusCode
				is eu.kanade.tachiyomi.network.HttpException -> e.code
				else -> null
			}
		}
		.firstOrNull { it in TRANSIENT_SERVER_ERROR_CODES }

suspend fun <T> retryTransientServerError(
	maxRetries: Int = 2,
	initialDelayMs: Long = 700L,
	onRetry: () -> Unit = {},
	block: suspend () -> T,
): T {
	var attempt = 0
	var delayMs = initialDelayMs
	while (true) {
		try {
			return block()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			if (attempt >= maxRetries || e.findTransientServerErrorCode() == null) {
				throw e
			}
			attempt++
			onRetry()
			delay(delayMs)
			delayMs *= 2
		}
	}
}
