package io.github.landwarderer.futon.core.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Migration31To32 : Migration(31, 32) {

	override fun migrate(db: SupportSQLiteDatabase) {
		db.execSQL(
			"""CREATE TABLE IF NOT EXISTS `ai_page_translations` (
				`page_id` INTEGER NOT NULL,
				`target_lang` TEXT NOT NULL,
				`manga_id` INTEGER NOT NULL,
				`chapter_id` INTEGER NOT NULL,
				`page_url` TEXT NOT NULL,
				`bubbles_json` TEXT NOT NULL,
				`full_transcript` TEXT NOT NULL,
				`updated_at` INTEGER NOT NULL,
				PRIMARY KEY(`page_id`, `target_lang`)
			)""",
		)
		db.execSQL(
			"""CREATE TABLE IF NOT EXISTS `ai_manga_recaps` (
				`manga_id` INTEGER NOT NULL,
				`up_to_chapter_id` INTEGER NOT NULL,
				`target_lang` TEXT NOT NULL,
				`up_to_chapter_number` REAL NOT NULL,
				`summary_text` TEXT NOT NULL,
				`characters_json` TEXT NOT NULL,
				`cliffhanger_hook` TEXT NOT NULL,
				`updated_at` INTEGER NOT NULL,
				PRIMARY KEY(`manga_id`, `up_to_chapter_id`, `target_lang`)
			)""",
		)
		db.execSQL(
			"""CREATE TABLE IF NOT EXISTS `unlocked_achievements` (
				`achievement_id` TEXT NOT NULL,
				`unlocked_at` INTEGER NOT NULL,
				PRIMARY KEY(`achievement_id`)
			)""",
		)
	}
}
