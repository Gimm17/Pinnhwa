package io.github.landwarderer.futon.stats.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class ReadingStreakCalculatorTest {

	private val utc = ZoneOffset.UTC

	private fun epoch(date: LocalDate, hour: Int = 18): Long {
		return LocalDateTime.of(date.year, date.month, date.dayOfMonth, hour, 0)
			.toInstant(utc)
			.toEpochMilli()
	}

	@Test
	fun testCurrentAndLongestStreakWithYesterdayGrace() {
		val today = LocalDate.of(2026, 11, 17)
		val timestamps = listOf(
			// Old 5-day streak
			epoch(LocalDate.of(2026, 10, 1)),
			epoch(LocalDate.of(2026, 10, 2)),
			epoch(LocalDate.of(2026, 10, 3)),
			epoch(LocalDate.of(2026, 10, 4)),
			epoch(LocalDate.of(2026, 10, 5)),
			// Current 3-day streak ending yesterday (still active grace!)
			epoch(LocalDate.of(2026, 11, 14)),
			epoch(LocalDate.of(2026, 11, 15)),
			epoch(LocalDate.of(2026, 11, 16)),
		)

		val metrics = ReadingStreakCalculator.compute(timestamps, today = today, zoneId = utc)
		assertEquals(3, metrics.currentStreakDays)
		assertEquals(5, metrics.longestStreakDays)
		assertEquals(8, metrics.totalActiveDays)
		assertFalse(metrics.isActiveToday)
	}

	@Test
	fun testLateNightSessionAndActiveToday() {
		val today = LocalDate.of(2026, 11, 17)
		val timestamps = listOf(
			epoch(today.minusDays(1), hour = 20),
			epoch(today, hour = 2), // 02:00 AM -> late night owl!
		)
		val metrics = ReadingStreakCalculator.compute(timestamps, today = today, zoneId = utc)
		assertEquals(2, metrics.currentStreakDays)
		assertTrue(metrics.isActiveToday)
		assertTrue(metrics.hasLateNightSession)
	}

	@Test
	fun testAchievementEvaluationAndPersona() {
		val metrics = StreakMetrics(
			currentStreakDays = 7,
			longestStreakDays = 10,
			totalActiveDays = 14,
			isActiveToday = true,
			hasLateNightSession = true,
		)
		val snapshot = ReadingSummarySnapshot(
			streak = metrics,
			totalDurationMs = 12L * 3_600_000L,
			totalPagesRead = 1250,
			totalSeriesRead = 15,
			completedSeriesCount = 2,
			favouriteCount = 22,
			topMangaTitle = "Solo Leveling",
			topGenre = "Action",
		)

		val badges = AchievementCatalog.evaluate(snapshot, emptyMap())
		val byId = badges.associateBy { it.id }

		assertTrue(byId.getValue("first_chapter").isUnlocked)
		assertTrue(byId.getValue("streak_7").isUnlocked)
		assertTrue(byId.getValue("pages_1000").isUnlocked)
		assertTrue(byId.getValue("hours_10").isUnlocked)
		assertTrue(byId.getValue("collector_20").isUnlocked)
		assertTrue(byId.getValue("night_owl").isUnlocked)
		assertFalse(byId.getValue("streak_30").isUnlocked)
		assertFalse(byId.getValue("series_50").isUnlocked)
	}
}
