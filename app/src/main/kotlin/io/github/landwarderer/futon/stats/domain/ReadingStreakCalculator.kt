package io.github.landwarderer.futon.stats.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class StreakMetrics(
	val currentStreakDays: Int,
	val longestStreakDays: Int,
	val totalActiveDays: Int,
	val isActiveToday: Boolean,
	val hasLateNightSession: Boolean,
)

object ReadingStreakCalculator {

	fun compute(
		timestampsMs: Collection<Long>,
		today: LocalDate = LocalDate.now(),
		zoneId: ZoneId = ZoneId.systemDefault(),
	): StreakMetrics {
		if (timestampsMs.isEmpty()) {
			return StreakMetrics(
				currentStreakDays = 0,
				longestStreakDays = 0,
				totalActiveDays = 0,
				isActiveToday = false,
				hasLateNightSession = false,
			)
		}

		val dates = HashSet<LocalDate>(timestampsMs.size)
		var hasLateNight = false
		for (ts in timestampsMs) {
			if (ts <= 0L) continue
			val zoned = Instant.ofEpochMilli(ts).atZone(zoneId)
			dates.add(zoned.toLocalDate())
			if (zoned.hour in 0..4) {
				hasLateNight = true
			}
		}

		if (dates.isEmpty()) {
			return StreakMetrics(0, 0, 0, isActiveToday = false, hasLateNightSession = false)
		}

		val sorted = dates.sorted()
		var longest = 1
		var running = 1
		for (i in 1 until sorted.size) {
			if (sorted[i - 1].plusDays(1) == sorted[i]) {
				running++
				if (running > longest) {
					longest = running
				}
			} else {
				running = 1
			}
		}

		val isActiveToday = today in dates
		var anchor = when {
			isActiveToday -> today
			today.minusDays(1) in dates -> today.minusDays(1)
			else -> null
		}
		var current = 0
		while (anchor != null && anchor in dates) {
			current++
			anchor = anchor.minusDays(1)
		}

		return StreakMetrics(
			currentStreakDays = current,
			longestStreakDays = maxOf(longest, current),
			totalActiveDays = dates.size,
			isActiveToday = isActiveToday,
			hasLateNightSession = hasLateNight,
		)
	}
}
