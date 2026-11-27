package io.github.landwarderer.futon.stats.domain

data class ReadingSummarySnapshot(
	val streak: StreakMetrics,
	val totalDurationMs: Long,
	val totalPagesRead: Int,
	val totalSeriesRead: Int,
	val completedSeriesCount: Int,
	val favouriteCount: Int,
	val topMangaTitle: String?,
	val topGenre: String?,
) {
	val totalHours: Double
		get() = totalDurationMs / 3_600_000.0
}

data class AchievementProgress(
	val id: String,
	val title: String,
	val description: String,
	val currentValue: Int,
	val targetValue: Int,
	val isUnlocked: Boolean,
	val unlockedAt: Long?,
)

data class AchievementsDashboard(
	val snapshot: ReadingSummarySnapshot,
	val achievements: List<AchievementProgress>,
	val personaTitle: String,
)

object AchievementCatalog {

	private data class Spec(
		val id: String,
		val title: String,
		val description: String,
		val target: Int,
		val selector: (ReadingSummarySnapshot) -> Int,
	)

	private val specs = listOf(
		Spec(
			id = "first_chapter",
			title = "First Panel",
			description = "Start reading your first series on Pinnhwa",
			target = 1,
			selector = { it.totalSeriesRead },
		),
		Spec(
			id = "streak_3",
			title = "3-Day Spark",
			description = "Maintain a 3-day reading streak",
			target = 3,
			selector = { it.streak.longestStreakDays },
		),
		Spec(
			id = "streak_7",
			title = "Weekly Warrior",
			description = "Maintain a 7-day reading streak",
			target = 7,
			selector = { it.streak.longestStreakDays },
		),
		Spec(
			id = "streak_30",
			title = "Unbreakable Sovereign",
			description = "Achieve a 30-day reading streak",
			target = 30,
			selector = { it.streak.longestStreakDays },
		),
		Spec(
			id = "pages_100",
			title = "Page Turner",
			description = "Scroll through 100 comic pages",
			target = 100,
			selector = { it.totalPagesRead },
		),
		Spec(
			id = "pages_1000",
			title = "Scroll Master",
			description = "Read 1,000 comic pages",
			target = 1000,
			selector = { it.totalPagesRead },
		),
		Spec(
			id = "pages_10000",
			title = "Archmage of Panels",
			description = "Reach 10,000 pages read",
			target = 10000,
			selector = { it.totalPagesRead },
		),
		Spec(
			id = "hours_10",
			title = "Deep Binge",
			description = "Spend 10 total hours reading",
			target = 10,
			selector = { it.totalHours.toInt() },
		),
		Spec(
			id = "series_10",
			title = "Realm Explorer",
			description = "Explore 10 different series",
			target = 10,
			selector = { it.totalSeriesRead },
		),
		Spec(
			id = "series_50",
			title = "Multiverse Traveler",
			description = "Explore 50 different series",
			target = 50,
			selector = { it.totalSeriesRead },
		),
		Spec(
			id = "collector_20",
			title = "Vault Keeper",
			description = "Save 20 titles to Favorites",
			target = 20,
			selector = { it.favouriteCount },
		),
		Spec(
			id = "night_owl",
			title = "Midnight Reader",
			description = "Read a chapter after midnight (00:00–04:59)",
			target = 1,
			selector = { if (it.streak.hasLateNightSession) 1 else 0 },
		),
	)

	fun evaluate(
		snapshot: ReadingSummarySnapshot,
		persistedUnlockTimes: Map<String, Long>,
	): List<AchievementProgress> {
		return specs.map { spec ->
			val current = spec.selector(snapshot).coerceAtLeast(0)
			val storedTime = persistedUnlockTimes[spec.id]
			val unlocked = storedTime != null || current >= spec.target
			AchievementProgress(
				id = spec.id,
				title = spec.title,
				description = spec.description,
				currentValue = minOf(current, spec.target),
				targetValue = spec.target,
				isUnlocked = unlocked,
				unlockedAt = storedTime,
			)
		}
	}

	fun resolvePersonaTitle(snapshot: ReadingSummarySnapshot): String = when {
		snapshot.streak.currentStreakDays >= 14 -> "Shadow Sovereign"
		snapshot.streak.hasLateNightSession && snapshot.totalHours >= 15.0 -> "Midnight Binge Architect"
		snapshot.topGenre.orEmpty().contains("Martial", ignoreCase = true) ||
			snapshot.topGenre.orEmpty().contains("Murim", ignoreCase = true) -> "Grand Murim Master"
		snapshot.topGenre.orEmpty().contains("Romance", ignoreCase = true) -> "Royal Court Chronicler"
		snapshot.totalSeriesRead >= 30 -> "Multiverse Wanderer"
		snapshot.totalPagesRead >= 1000 -> "Tower Climber"
		else -> "Onyx Seeker"
	}
}
