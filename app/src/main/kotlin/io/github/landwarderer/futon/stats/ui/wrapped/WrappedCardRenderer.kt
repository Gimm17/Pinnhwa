package io.github.landwarderer.futon.stats.ui.wrapped

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import io.github.landwarderer.futon.BuildConfig
import io.github.landwarderer.futon.stats.domain.AchievementsDashboard
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object WrappedCardRenderer {

	private const val CARD_WIDTH = 1080
	private const val CARD_HEIGHT = 1440

	fun render(dashboard: AchievementsDashboard): Bitmap {
		val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val snap = dashboard.snapshot
		val unlockedCount = dashboard.achievements.count { it.isUnlocked }

		val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = LinearGradient(
				0f,
				0f,
				CARD_WIDTH.toFloat(),
				CARD_HEIGHT.toFloat(),
				intArrayOf(
					Color.parseColor("#0B0A09"),
					Color.parseColor("#161310"),
					Color.parseColor("#0D0D0D"),
				),
				floatArrayOf(0f, 0.55f, 1f),
				Shader.TileMode.CLAMP,
			)
		}
		canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), bgPaint)

		val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = RadialGradient(
				860f,
				220f,
				520f,
				intArrayOf(Color.parseColor("#44FEA628"), Color.TRANSPARENT),
				null,
				Shader.TileMode.CLAMP,
			)
		}
		canvas.drawCircle(860f, 220f, 520f, glowPaint)

		val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = 4f
			color = Color.parseColor("#55FEA628")
		}
		canvas.drawRoundRect(RectF(36f, 36f, CARD_WIDTH - 36f, CARD_HEIGHT - 36f), 44f, 44f, borderPaint)

		val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#FEA628")
			textSize = 34f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
			letterSpacing = 0.16f
		}
		canvas.drawText("PINNHWA WRAPPED", 84f, 128f, brandPaint)

		val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#A48C7F")
			textSize = 28f
		}
		canvas.drawText("READING JOURNEY SNAPSHOT", 84f, 174f, subtitlePaint)

		// Persona badge
		val badgeRect = RectF(84f, 214f, 560f, 286f)
		val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#24FEA628")
		}
		val badgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = 2f
			color = Color.parseColor("#FEA628")
		}
		canvas.drawRoundRect(badgeRect, 36f, 36f, badgeFill)
		canvas.drawRoundRect(badgeRect, 36f, 36f, badgeStroke)

		val personaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#FEA628")
			textSize = 30f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		canvas.drawText(dashboard.personaTitle.uppercase(Locale.US), 116f, 260f, personaPaint)

		// Giant Streak Stat
		val heroNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#F1DFD5")
			textSize = 144f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		canvas.drawText("${snap.streak.currentStreakDays}", 84f, 460f, heroNumPaint)

		val heroLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#FEA628")
			textSize = 42f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		canvas.drawText("DAY STREAK", 84f, 520f, heroLabelPaint)

		val bestStreakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#A48C7F")
			textSize = 30f
		}
		canvas.drawText(
			"Best streak: ${snap.streak.longestStreakDays} days · ${snap.streak.totalActiveDays} active days",
			84f,
			568f,
			bestStreakPaint,
		)

		// 2x2 Bento Stat Cards
		val hoursStr = String.format(Locale.US, "%.1f hrs", snap.totalHours)
		drawStatTile(canvas, 84f, 624f, 444f, 190f, "TIME READ", hoursStr)
		drawStatTile(canvas, 552f, 624f, 444f, 190f, "PAGES SCROLLED", snap.totalPagesRead.toString())
		drawStatTile(canvas, 84f, 838f, 444f, 190f, "SERIES EXPLORED", snap.totalSeriesRead.toString())
		drawStatTile(
			canvas,
			552f,
			838f,
			444f,
			190f,
			"BADGES",
			"$unlockedCount / ${dashboard.achievements.size}",
		)

		// Top Series & Top Genre Spotlight
		val spotlightRect = RectF(84f, 1064f, CARD_WIDTH - 84f, 1296f)
		val tileFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1C1A18") }
		val tileBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = 2f
			color = Color.parseColor("#33F1DFD5")
		}
		canvas.drawRoundRect(spotlightRect, 28f, 28f, tileFill)
		canvas.drawRoundRect(spotlightRect, 28f, 28f, tileBorder)

		val sectionLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#FEA628")
			textSize = 26f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		val titleTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#F1DFD5")
			textSize = 40f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		canvas.drawText("MOST READ SERIES", 120f, 1122f, sectionLabelPaint)
		val ellipsizedSeries = TextUtils.ellipsize(
			snap.topMangaTitle ?: "Start reading to crown a series",
			titleTextPaint,
			830f,
			TextUtils.TruncateAt.END,
		).toString()
		canvas.drawText(ellipsizedSeries, 120f, 1176f, titleTextPaint)

		canvas.drawText("TOP GENRE", 120f, 1232f, sectionLabelPaint)
		val genrePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#F1DFD5")
			textSize = 32f
		}
		canvas.drawText(snap.topGenre ?: "Eclectic Reader", 120f, 1272f, genrePaint)

		val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#77F1DFD5")
			textSize = 26f
		}
		canvas.drawText("Pinnhwa Manga & Manhwa Reader", 84f, 1372f, footerPaint)

		return bitmap
	}

	private fun drawStatTile(
		canvas: Canvas,
		left: Float,
		top: Float,
		width: Float,
		height: Float,
		label: String,
		value: String,
	) {
		val rect = RectF(left, top, left + width, top + height)
		val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#181614") }
		val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = 2f
			color = Color.parseColor("#2CF1DFD5")
		}
		canvas.drawRoundRect(rect, 28f, 28f, fill)
		canvas.drawRoundRect(rect, 28f, 28f, stroke)

		val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#A48C7F")
			textSize = 24f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
			letterSpacing = 0.08f
		}
		val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.parseColor("#F1DFD5")
			textSize = 54f
			typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		}
		canvas.drawText(label, left + 32f, top + 58f, labelPaint)
		canvas.drawText(value, left + 32f, top + 138f, valuePaint)
	}

	fun writeCachePng(context: Context, bitmap: Bitmap): Uri {
		val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
		val outFile = File(dir, "pinnhwa_wrapped.png")
		FileOutputStream(outFile).use { stream ->
			bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
		}
		return FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", outFile)
	}

	fun saveToPictures(context: Context, bitmap: Bitmap): Uri {
		val fileName = "Pinnhwa_Wrapped_${System.currentTimeMillis()}.png"
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			val values = ContentValues().apply {
				put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
				put(MediaStore.Images.Media.MIME_TYPE, "image/png")
				put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Pinnhwa")
				put(MediaStore.Images.Media.IS_PENDING, 1)
			}
			val resolver = context.contentResolver
			val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
				?: throw IllegalStateException("Failed to create MediaStore image entry")
			resolver.openOutputStream(uri)?.use { stream ->
				bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
			}
			values.clear()
			values.put(MediaStore.Images.Media.IS_PENDING, 0)
			resolver.update(uri, values, null, null)
			return uri
		} else {
			@Suppress("DEPRECATION")
			val picturesDir = File(
				Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
				"Pinnhwa",
			).apply { mkdirs() }
			val outFile = File(picturesDir, fileName)
			FileOutputStream(outFile).use { stream ->
				bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
			}
			return Uri.fromFile(outFile)
		}
	}
}
