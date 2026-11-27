package io.github.landwarderer.futon.scrobbling.discord.ui

import android.app.Activity
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.ui.DefaultActivityLifecycleCallbacks
import io.github.landwarderer.futon.details.ui.DetailsActivity
import io.github.landwarderer.futon.explore.ui.vibe.AiVibeDiscoveryActivity
import io.github.landwarderer.futon.novel.ui.reader.NovelReaderActivity
import io.github.landwarderer.futon.novel.ui.reader.pdf.PdfReaderActivity
import io.github.landwarderer.futon.reader.ui.ReaderActivity
import io.github.landwarderer.futon.search.ui.multi.SearchActivity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Updates Discord Rich Presence with a clean browsing label when navigating non-reader screens.
 */
@Singleton
class DiscordLifecycleObserver @Inject constructor(
	private val discordRpc: DiscordRpc,
) : DefaultActivityLifecycleCallbacks {

	override fun onActivityResumed(activity: Activity) {
		when (activity) {
			is ReaderActivity,
			is NovelReaderActivity,
			is PdfReaderActivity,
			is DiscordAuthActivity -> Unit

			is SearchActivity,
			is AiVibeDiscoveryActivity -> discordRpc.updateBrowsing(R.string.discord_state_searching)

			is DetailsActivity -> discordRpc.updateBrowsing(R.string.discord_state_exploring)

			else -> discordRpc.updateBrowsing(R.string.discord_state_browsing_library)
		}
	}
}
