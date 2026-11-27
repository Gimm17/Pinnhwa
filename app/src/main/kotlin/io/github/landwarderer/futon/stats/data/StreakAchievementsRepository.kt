package io.github.landwarderer.futon.stats.data

import io.github.landwarderer.futon.core.db.MangaDatabase
import io.github.landwarderer.futon.stats.domain.AchievementCatalog
import io.github.landwarderer.futon.stats.domain.AchievementsDashboard
import io.github.landwarderer.futon.stats.domain.ReadingStreakCalculator
import io.github.landwarderer.futon.stats.domain.ReadingSummarySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreakAchievementsRepository @Inject constructor(
	private val db: MangaDatabase,
) {

	suspend fun loadDashboard(): AchievementsDashboard = withContext(Dispatchers.IO) {
		val statsList = db.getStatsDao().findAllStats()
		val historyList = db.getHistoryDao().findAll(0, 1000)
		val favouritesCount = db.getFavouritesDao().findAll().size

		val timestamps = ArrayList<Long>(statsList.size + historyList.size * 2)
		var totalDurationMs = 0L
		var totalPagesRead = 0
		val mangaIds = HashSet<Long>()

		for (stat in statsList) {
			timestamps.add(stat.startedAt)
			totalDurationMs += stat.duration.coerceAtLeast(0L)
			totalPagesRead += stat.pages.coerceAtLeast(0)
			mangaIds.add(stat.mangaId)
		}

		var completedCount = 0
		for (entry in historyList) {
			timestamps.add(entry.history.createdAt)
			timestamps.add(entry.history.updatedAt)
			mangaIds.add(entry.manga.id)
			if (entry.history.percent >= 0.99f) {
				completedCount++
			}
		}

		val durationByManga = db.getStatsDao().getDurationStats(0L, null, emptySet())
		val topMangaFromStats = durationByManga.entries.maxByOrNull { it.value }?.key?.title
		val topMangaTitle = topMangaFromStats ?: historyList.firstOrNull()?.manga?.title

		val tagDurations = db.getStatsDao().getTagDurationStats(0L, null, emptySet())
		val topGenreFromStats = tagDurations.entries.maxByOrNull { it.value }?.key
		val topGenre = topGenreFromStats ?: historyList
			.flatMap { it.tags }
			.groupingBy { it.title }
			.eachCount()
			.maxByOrNull { it.value }
			?.key

		val streak = ReadingStreakCalculator.compute(timestamps)
		val snapshot = ReadingSummarySnapshot(
			streak = streak,
			totalDurationMs = totalDurationMs,
			totalPagesRead = totalPagesRead,
			totalSeriesRead = mangaIds.size,
			completedSeriesCount = completedCount,
			favouriteCount = favouritesCount,
			topMangaTitle = topMangaTitle,
			topGenre = topGenre,
		)

		val achievementsDao = db.getAchievementsDao()
		val persisted = achievementsDao.findAll().associate { it.achievementId to it.unlockedAt }
		val evaluated = AchievementCatalog.evaluate(snapshot, persisted)

		val now = System.currentTimeMillis()
		val newlyUnlocked = evaluated
			.filter { it.isUnlocked && it.id !in persisted }
			.map { AchievementEntity(achievementId = it.id, unlockedAt = now) }

		val finalMap = persisted.toMutableMap()
		if (newlyUnlocked.isNotEmpty()) {
			achievementsDao.insertMissing(newlyUnlocked)
			newlyUnlocked.forEach { finalMap[it.achievementId] = it.unlockedAt }
		}

		val finalEvaluated = evaluated.map { item ->
			val ts = finalMap[item.id]
			if (ts != null) item.copy(unlockedAt = ts, isUnlocked = true) else item
		}

		AchievementsDashboard(
			snapshot = snapshot,
			achievements = finalEvaluated,
			personaTitle = AchievementCatalog.resolvePersonaTitle(snapshot),
		)
	}
}
