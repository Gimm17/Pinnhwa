package io.github.landwarderer.futon.ai.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
	tableName = "ai_manga_recaps",
	primaryKeys = ["manga_id", "up_to_chapter_id", "target_lang"],
)
data class AiMangaRecapEntity(
	@ColumnInfo(name = "manga_id") val mangaId: Long,
	@ColumnInfo(name = "up_to_chapter_id") val upToChapterId: Long,
	@ColumnInfo(name = "target_lang") val targetLang: String,
	@ColumnInfo(name = "up_to_chapter_number") val upToChapterNumber: Float,
	@ColumnInfo(name = "summary_text") val summaryText: String,
	@ColumnInfo(name = "characters_json") val charactersJson: String,
	@ColumnInfo(name = "cliffhanger_hook") val cliffhangerHook: String,
	@ColumnInfo(name = "updated_at") val updatedAt: Long,
)
