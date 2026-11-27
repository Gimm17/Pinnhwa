package io.github.landwarderer.futon.stats.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AchievementsDao {

	@Query("SELECT * FROM unlocked_achievements ORDER BY unlocked_at DESC")
	suspend fun findAll(): List<AchievementEntity>

	@Insert(onConflict = OnConflictStrategy.IGNORE)
	suspend fun insertMissing(entities: List<AchievementEntity>)
}
