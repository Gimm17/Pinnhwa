package io.github.landwarderer.futon.stats.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "unlocked_achievements")
data class AchievementEntity(
	@PrimaryKey
	@ColumnInfo(name = "achievement_id")
	val achievementId: String,
	@ColumnInfo(name = "unlocked_at")
	val unlockedAt: Long,
)
