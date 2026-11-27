package io.github.landwarderer.futon.core.util.ext

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jsoup.HttpStatusException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpRetryTest {

	@Test
	fun testFindTransientServerErrorCodeDetects502AndWrappedCauses() {
		assertEquals(502, HttpStatusException("Bad Gateway", 502, "https://storage.shngm.id/1.jpg").findTransientServerErrorCode())
		assertEquals(503, IllegalStateException(HttpStatusException("Unavailable", 503, "https://example.com")).findTransientServerErrorCode())
		assertEquals(504, HttpStatusException("Gateway Timeout", 504, "https://example.com").findTransientServerErrorCode())
		assertEquals(522, HttpStatusException("Timeout", 522, "https://example.com").findTransientServerErrorCode())

		assertNull(HttpStatusException("Not Found", 404, "https://example.com").findTransientServerErrorCode())
		assertNull(HttpStatusException("Forbidden", 403, "https://example.com").findTransientServerErrorCode())
		assertNull(IllegalArgumentException("Other").findTransientServerErrorCode())
	}

	@Test
	fun testRetryTransientServerErrorSucceedsOnSecondAttemptAfter502() = runTest {
		var attempts = 0
		var retries = 0
		val result = retryTransientServerError(
			maxRetries = 2,
			initialDelayMs = 1L,
			onRetry = { retries++ },
		) {
			attempts++
			if (attempts < 2) {
				throw HttpStatusException("Bad Gateway", 502, "https://storage.shngm.id/p1.jpg")
			}
			"ok"
		}
		assertEquals("ok", result)
		assertEquals(2, attempts)
		assertEquals(1, retries)
	}

	@Test
	fun testRetryTransientServerErrorDoesNotRetryNonTransientHttp404() = runTest {
		var attempts = 0
		var caught: Throwable? = null
		try {
			retryTransientServerError(maxRetries = 2, initialDelayMs = 1L) {
				attempts++
				throw HttpStatusException("Not Found", 404, "https://example.com/missing.jpg")
			}
		} catch (e: HttpStatusException) {
			caught = e
		}
		assertEquals(404, (caught as? HttpStatusException)?.statusCode)
		assertEquals(1, attempts)
	}

	@Test
	fun testRetryTransientServerErrorExhaustsRetriesAndRethrows502() = runTest {
		var attempts = 0
		var caught: HttpStatusException? = null
		try {
			retryTransientServerError(maxRetries = 2, initialDelayMs = 1L) {
				attempts++
				throw HttpStatusException("Bad Gateway", 502, "https://example.com/p.jpg")
			}
		} catch (e: HttpStatusException) {
			caught = e
		}
		assertEquals(502, caught?.statusCode)
		assertEquals(3, attempts)
	}

	@Test
	fun testRetryTransientServerErrorRethrowsCancellationImmediately() = runTest {
		var attempts = 0
		var caught: CancellationException? = null
		try {
			retryTransientServerError(maxRetries = 2, initialDelayMs = 1L) {
				attempts++
				throw CancellationException("cancelled")
			}
		} catch (e: CancellationException) {
			caught = e
		}
		assertEquals("cancelled", caught?.message)
		assertEquals(1, attempts)
	}
}
