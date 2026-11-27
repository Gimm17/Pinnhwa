package io.github.landwarderer.futon.scrobbling.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.landwarderer.futon.scrobbling.discord.ui.DiscordPresenceSession
import io.github.landwarderer.futon.scrobbling.discord.ui.DiscordRpcDeliveryTracker

class DiscordPresenceSessionTest {

	@Test
	fun testContinuousSessionTimestampAcrossBrowsingAndReadingTransitions() {
		var now = 1_000_000L
		val session = DiscordPresenceSession(clock = { now })

		val browsing1 = requireNotNull(session.onBrowsing(labelResId = 101))
		assertEquals(DiscordPresenceSession.Mode.BROWSING, browsing1.mode)
		assertEquals(1_000_000L, browsing1.sessionStartMillis)
		assertEquals(101, browsing1.browsingLabelResId)

		now += 60_000L
		val reading1 = session.onReading(isNsfwBlocked = false, fallbackBrowsingLabelResId = 101)
		assertEquals(DiscordPresenceSession.Mode.READING, reading1.mode)
		assertEquals(1_000_000L, reading1.sessionStartMillis)

		// Next chapter / another title keeps exact same start timestamp.
		now += 120_000L
		val reading2 = session.onReading(isNsfwBlocked = false, fallbackBrowsingLabelResId = 101)
		assertEquals(DiscordPresenceSession.Mode.READING, reading2.mode)
		assertEquals(1_000_000L, reading2.sessionStartMillis)

		// Backing out to browse library keeps exact same start timestamp.
		now += 30_000L
		val browsing2 = requireNotNull(session.onBrowsing(labelResId = 102))
		assertEquals(DiscordPresenceSession.Mode.BROWSING, browsing2.mode)
		assertEquals(1_000_000L, browsing2.sessionStartMillis)
		assertEquals(102, browsing2.browsingLabelResId)
	}

	@Test
	fun testNsfwBlockedFallsBackToBrowsingWithoutResettingTimer() {
		var now = 2_000_000L
		val session = DiscordPresenceSession(clock = { now })

		val initialReading = session.onReading(isNsfwBlocked = false, fallbackBrowsingLabelResId = 201)
		assertEquals(2_000_000L, initialReading.sessionStartMillis)

		now += 45_000L
		val nsfwFallback = session.onReading(isNsfwBlocked = true, fallbackBrowsingLabelResId = 201)
		assertEquals(DiscordPresenceSession.Mode.BROWSING, nsfwFallback.mode)
		assertEquals(201, nsfwFallback.browsingLabelResId)
		assertEquals(2_000_000L, nsfwFallback.sessionStartMillis)
	}

	@Test
	fun testManualStopBlocksBrowsingUntilReadingOrSettingsReEnabled() {
		var now = 3_000_000L
		val session = DiscordPresenceSession(clock = { now })

		assertNotNull(session.onBrowsing(labelResId = 301))

		now += 15_000L
		val stopped = session.onStop(manual = true)
		assertEquals(DiscordPresenceSession.Mode.STOPPED, stopped.mode)
		assertEquals(0L, stopped.sessionStartMillis)
		assertTrue(stopped.isManuallyStopped)

		// Switching between non-reader screens does not auto-resume after manual Stop.
		now += 5_000L
		assertNull(session.onBrowsing(labelResId = 302))

		// Starting reading clears manual stop and begins a new session timestamp.
		now += 10_000L
		val resumedByReading = session.onReading(isNsfwBlocked = false, fallbackBrowsingLabelResId = 301)
		assertEquals(DiscordPresenceSession.Mode.READING, resumedByReading.mode)
		assertFalse(resumedByReading.isManuallyStopped)
		assertEquals(3_030_000L, resumedByReading.sessionStartMillis)

		// Another manual stop can also be cleared via settings change before browsing resumes.
		now += 20_000L
		session.onStop(manual = true)
		val afterSettings = session.onSettingsEnabledOrChanged()
		assertFalse(afterSettings.isManuallyStopped)

		now += 5_000L
		val resumedAfterSettings = requireNotNull(session.onBrowsing(labelResId = 303))
		assertEquals(DiscordPresenceSession.Mode.BROWSING, resumedAfterSettings.mode)
		assertEquals(3_055_000L, resumedAfterSettings.sessionStartMillis)
	}

	@Test
	fun testNonManualStopResetsTimerAndAllowsSubsequentBrowsing() {
		var now = 4_000_000L
		val session = DiscordPresenceSession(clock = { now })

		session.onBrowsing(labelResId = 401)
		now += 90_000L

		val stopped = session.onStop(manual = false)
		assertEquals(DiscordPresenceSession.Mode.STOPPED, stopped.mode)
		assertEquals(0L, stopped.sessionStartMillis)
		assertFalse(stopped.isManuallyStopped)

		now += 10_000L
		val restarted = requireNotNull(session.onBrowsing(labelResId = 402))
		assertEquals(DiscordPresenceSession.Mode.BROWSING, restarted.mode)
		assertEquals(4_100_000L, restarted.sessionStartMillis)
	}

	@Test
	fun testDeliveryTrackerSwitchesTitleImmediatelyAfterSearchAndReconnect() {
		val tracker = DiscordRpcDeliveryTracker()

		// Reading Manhwa 1 confirmed at t=1000
		assertFalse(tracker.shouldSkipEnqueue("reading:1:51", isJobActive = false, isClientConnected = false))
		assertTrue(tracker.isImmediateUpdate("reading:1:51"))
		tracker.onEnqueued("reading:1:51")
		tracker.onConfirmed("reading:1:51", elapsedMs = 1_000L)

		// While reading same chapter on page scroll when socket is healthy, duplicate enqueue is skipped
		assertTrue(tracker.shouldSkipEnqueue("reading:1:51", isJobActive = false, isClientConnected = true))

		// Gateway hits RESUMED / disconnect -> marks needsReconnect
		tracker.markNeedsReconnect()

		// User searches, then switches to Manhwa 2 before Search even finishes or after it confirms
		assertFalse(tracker.shouldSkipEnqueue("browsing:search", isJobActive = false, isClientConnected = true))
		assertTrue(tracker.isImmediateUpdate("browsing:search"))
		tracker.onEnqueued("browsing:search")

		// Rapid switch to Manhwa 2 while Search was in-flight: must NOT skip Manhwa 2 and must stay immediate
		assertFalse(tracker.shouldSkipEnqueue("reading:2:5", isJobActive = true, isClientConnected = true))
		assertTrue(tracker.isImmediateUpdate("reading:2:5"))
		tracker.onEnqueued("reading:2:5")

		// Duplicate onResume/Page-1 event for Manhwa 2 while Manhwa 2 is already in-flight IS skipped (no self-cancel)
		assertTrue(tracker.shouldSkipEnqueue("reading:2:5", isJobActive = true, isClientConnected = true))

		// Even if Manhwa 2 send aborts, next try remains immediate because confirmedKey != reading:2:5
		tracker.onSendAborted("reading:2:5")
		assertFalse(tracker.shouldSkipEnqueue("reading:2:5", isJobActive = false, isClientConnected = true))
		assertTrue(tracker.isImmediateUpdate("reading:2:5"))

		tracker.onEnqueued("reading:2:5")
		tracker.onConfirmed("reading:2:5", elapsedMs = 5_000L)
		assertFalse(tracker.consumeNeedsReconnect())
		assertTrue(tracker.shouldSkipEnqueue("reading:2:5", isJobActive = false, isClientConnected = true))
	}
}
