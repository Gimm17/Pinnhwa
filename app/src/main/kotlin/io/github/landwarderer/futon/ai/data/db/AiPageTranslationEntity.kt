package io.github.landwarderer.futon.ai.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
	tableName = "ai_page_translations",
	primaryKeys = ["page_id", "target_lang"],
)
data class AiPageTranslationEntity(
	@ColumnInfo(name = "page_id") val pageId: Long,
	@ColumnInfo(name = "target_lang") val targetLang: String,
	@ColumnInfo(name = "manga_id") val mangaId: Long,
	@ColumnInfo(name = "chapter_id") val chapterId: Long,
	@ColumnInfo(name = "page_url") val pageUrl: String,
	@ColumnInfo(name = "bubbles_json") val bubblesJson: String,
	@ColumnInfo(name = "full_transcript") val fullTranscript: String,
	@ColumnInfo(name = "updated_at") val updatedAt: Long,
)
