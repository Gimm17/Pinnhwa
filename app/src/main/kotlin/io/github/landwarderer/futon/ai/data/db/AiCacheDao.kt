package io.github.landwarderer.futon.ai.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface AiCacheDao {

	@Query("SELECT * FROM ai_page_translations WHERE page_id = :pageId AND target_lang = :targetLang LIMIT 1")
	suspend fun getPageTranslation(pageId: Long, targetLang: String): AiPageTranslationEntity?

	@Upsert
	suspend fun upsertPageTranslation(entity: AiPageTranslationEntity)

	@Query("DELETE FROM ai_page_translations WHERE page_id = :pageId AND target_lang = :targetLang")
	suspend fun deletePageTranslation(pageId: Long, targetLang: String)

	@Query("DELETE FROM ai_page_translations")
	suspend fun clearPageTranslations()

	@Query(
		"SELECT * FROM ai_manga_recaps WHERE manga_id = :mangaId " +
			"AND up_to_chapter_id = :chapterId AND target_lang = :targetLang LIMIT 1",
	)
	suspend fun getMangaRecap(mangaId: Long, chapterId: Long, targetLang: String): AiMangaRecapEntity?

	@Upsert
	suspend fun upsertMangaRecap(entity: AiMangaRecapEntity)

	@Query("DELETE FROM ai_manga_recaps WHERE manga_id = :mangaId")
	suspend fun clearMangaRecaps(mangaId: Long)
}
