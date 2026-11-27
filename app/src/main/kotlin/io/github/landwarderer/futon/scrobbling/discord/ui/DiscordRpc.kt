package io.github.landwarderer.futon.scrobbling.discord.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.AnyThread
import androidx.annotation.StringRes
import androidx.collection.ArrayMap
import com.my.kizzyrpc.KizzyRPC
import com.my.kizzyrpc.entities.presence.Activity
import com.my.kizzyrpc.entities.presence.Assets
import com.my.kizzyrpc.entities.presence.Metadata
import com.my.kizzyrpc.entities.presence.Timestamps
import com.my.kizzyrpc.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.utf8Size
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.LocalizedAppContext
import io.github.landwarderer.futon.core.model.getTitle
import io.github.landwarderer.futon.core.model.isNsfw
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.util.ext.isHttpUrl
import io.github.landwarderer.futon.core.util.ext.printStackTraceDebug
import io.github.landwarderer.futon.reader.ui.pager.ReaderUiState
import io.github.landwarderer.futon.scrobbling.discord.data.DiscordRepository
import io.github.landwarderer.futon.scrobbling.discord.service.DiscordPresenceService
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

private const val STATUS_ONLINE = "online"
private const val BUTTON_TEXT_LIMIT = 32
private const val DEBOUNCE_TIMEOUT = 16_000L // 16 sec for same-chapter updates
private const val CHAPTER_CHANGE_COALESCE_MS = 250L
private const val RPC_SEND_TIMEOUT_MS = 10_000L
private const val MEDIA_PROXY_TIMEOUT_MS = 5_000L
private const val GATEWAY_RESUMED_RECOVERY_DELAY_MS = 1_000L

private val WATCHED_PREF_KEYS = setOf(
	AppSettings.KEY_DISCORD_RPC,
	AppSettings.KEY_DISCORD_TOKEN,
	AppSettings.KEY_DISCORD_ACTIVITY_TYPE,
	AppSettings.KEY_DISCORD_APP_ID,
	AppSettings.KEY_DISCORD_RPC_SKIP_NSFW,
)

data class DiscordNotificationState(
	val isActive: Boolean = false,
	val statusLine: String = "",
)

@Singleton
class DiscordRpc @Inject constructor(
	@LocalizedAppContext private val context: Context,
	private val settings: AppSettings,
	private val repository: DiscordRepository,
) : SharedPreferences.OnSharedPreferenceChangeListener {

	private data class ReadingRequest(
		val manga: Manga,
		val chapterNumber: Int,
		val chaptersTotal: Int,
		val fallbackChapterTitle: String?,
	)

	private inner class GatewayLogger : Logger {
		@Volatile
		var owner: KizzyRPC? = null

		override fun clear() = Unit

		override fun d(tag: String, event: String) = Unit

		override fun i(tag: String, event: String) {
			if (tag == "Gateway" && event.contains("Session Resumed", ignoreCase = true)) {
				// KizzyRPC does not flip `connected = true` on RESUMED, which stalls future sendActivity calls.
				onActiveClientDegraded(owner, triggerRefresh = true)
			}
		}

		override fun w(tag: String, event: String) {
			if (tag == "Gateway") {
				onActiveClientDegraded(owner, triggerRefresh = false)
			}
		}

		override fun e(tag: String, event: String) {
			if (tag == "Gateway") {
				onActiveClientDegraded(owner, triggerRefresh = false)
			}
		}
	}

	private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val defaultAppId = context.getString(R.string.discord_app_id)
	private val appName = context.getString(R.string.discord_rpc_app_name)
	private val appIcon = context.getString(R.string.app_icon_url).nullIfEmpty()
	private val mpCache = Collections.synchronizedMap(ArrayMap<String, String>())
	private val session = DiscordPresenceSession()
	private val deliveryTracker = DiscordRpcDeliveryTracker()

	private var rpc: KizzyRPC? = null
	private var activeToken: String? = null
	private var rpcUpdateJob: Job? = null
	private var recoveryJob: Job? = null
	private var latestPublished: Pair<String, Activity>? = null

	@Volatile
	private var lastReadingRequest: ReadingRequest? = null

	private val _notificationState = MutableStateFlow(DiscordNotificationState())
	val notificationState: StateFlow<DiscordNotificationState> = _notificationState.asStateFlow()

	init {
		settings.subscribe(this)
	}

	fun clearRpc() = stopSession(manual = false)

	fun stopSession(manual: Boolean = false) {
		val rpcToClose: KizzyRPC?
		synchronized(this) {
			rpcUpdateJob?.cancel()
			rpcUpdateJob = null
			recoveryJob?.cancel()
			recoveryJob = null
			rpcToClose = rpc
			rpc = null
			activeToken = null
			latestPublished = null
			deliveryTracker.reset()
			session.onStop(manual = manual)
		}
		closeClientAsync(rpcToClose, "DiscordRpc::closeRPC")
		_notificationState.value = DiscordNotificationState()
		DiscordPresenceService.stop(context)
	}

	fun setIdle() = Unit

	@AnyThread
	fun updateBrowsing(@StringRes labelResId: Int = R.string.discord_state_browsing_library) {
		if (!settings.isDiscordRpcEnabled || settings.discordToken == null) {
			ensureStoppedIfInactivePrefs()
			return
		}
		val snapshot = synchronized(this) {
			session.onBrowsing(labelResId)
		} ?: return
		pushBrowsingActivity(
			labelResId = labelResId,
			sessionStartMillis = snapshot.sessionStartMillis,
		)
	}

	@AnyThread
	fun updateRpc(manga: Manga, state: ReaderUiState) {
		updateRpc(
			manga = manga,
			chapterNumber = state.chapterNumber,
			chaptersTotal = state.chaptersTotal,
			fallbackChapterTitle = state.chapter.title,
		)
	}

	@AnyThread
	fun updateRpc(
		manga: Manga,
		chapterNumber: Int,
		chaptersTotal: Int,
		fallbackChapterTitle: String? = null,
	) {
		if (!settings.isDiscordRpcEnabled || settings.discordToken == null) {
			ensureStoppedIfInactivePrefs()
			return
		}
		lastReadingRequest = ReadingRequest(
			manga = manga,
			chapterNumber = chapterNumber,
			chaptersTotal = chaptersTotal,
			fallbackChapterTitle = fallbackChapterTitle,
		)
		val nsfwBlocked = settings.isDiscordRpcSkipNsfw && manga.isNsfw()
		val snapshot = synchronized(this) {
			session.onReading(
				isNsfwBlocked = nsfwBlocked,
				fallbackBrowsingLabelResId = R.string.discord_state_browsing_library,
			)
		}
		if (nsfwBlocked) {
			pushBrowsingActivity(
				labelResId = R.string.discord_state_browsing_library,
				sessionStartMillis = snapshot.sessionStartMillis,
			)
			return
		}

		val appId = settings.discordCustomAppId ?: defaultAppId
		val activityType = settings.discordActivityType
		val readingKey = "reading:${manga.id}:$chapterNumber:$activityType:$appId"

		val stateText = when {
			chaptersTotal > 0 && chapterNumber > 0 ->
				context.getString(R.string.chapter_d_of_d, chapterNumber, chaptersTotal)
			!fallbackChapterTitle.isNullOrBlank() -> fallbackChapterTitle
			chapterNumber > 0 -> context.getString(R.string.chapter_d, chapterNumber)
			else -> context.getString(R.string.reading_s, manga.title)
		}

		val buttons = mutableListOf<String>()
		val buttonUrls = mutableListOf<String>()
		if (manga.publicUrl.isHttpUrl()) {
			val sourceTitle = manga.source.getTitle(context)
			val label = context.getString(R.string.read_on_s, sourceTitle).truncateUtf8Bytes(BUTTON_TEXT_LIMIT)
			if (label.isNotEmpty()) {
				buttons.add(label)
				buttonUrls.add(manga.publicUrl)
			}
		}

		val coverUrl = manga.coverUrl?.takeIf { it.isHttpUrl() }
		_notificationState.value = DiscordNotificationState(
			isActive = true,
			statusLine = "${manga.title} • $stateText",
		)
		DiscordPresenceService.start(context)

		scheduleActivityUpdate(
			activityKey = readingKey,
			activity = Activity(
				applicationId = appId,
				name = appName,
				details = manga.title,
				state = stateText,
				type = activityType,
				timestamps = Timestamps(
					start = snapshot.sessionStartMillis,
				),
				assets = Assets(
					largeImage = coverUrl,
					largeText = context.getString(R.string.reading_s, manga.title),
					smallText = context.getString(R.string.discord_rpc_description).takeIf { appIcon != null },
					smallImage = appIcon,
				),
				buttons = buttons.takeIf { it.isNotEmpty() },
				metadata = Metadata(buttonUrls).takeIf { buttonUrls.isNotEmpty() },
			),
		)
	}

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		if (key != null && key !in WATCHED_PREF_KEYS) {
			return
		}
		if (!settings.isDiscordRpcEnabled || settings.discordToken == null) {
			stopSession(manual = false)
			return
		}
		val snapshot = synchronized(this) {
			deliveryTracker.reset()
			session.onSettingsEnabledOrChanged()
		}
		val reading = lastReadingRequest
		when {
			snapshot.mode == DiscordPresenceSession.Mode.READING && reading != null -> {
				updateRpc(
					manga = reading.manga,
					chapterNumber = reading.chapterNumber,
					chaptersTotal = reading.chaptersTotal,
					fallbackChapterTitle = reading.fallbackChapterTitle,
				)
			}
			snapshot.mode == DiscordPresenceSession.Mode.BROWSING -> {
				updateBrowsing(snapshot.browsingLabelResId ?: R.string.discord_state_browsing_library)
			}
			key == AppSettings.KEY_DISCORD_RPC || key == AppSettings.KEY_DISCORD_TOKEN -> {
				updateBrowsing(R.string.discord_state_browsing_library)
			}
		}
	}

	private fun pushBrowsingActivity(@StringRes labelResId: Int, sessionStartMillis: Long) {
		val appId = settings.discordCustomAppId ?: defaultAppId
		val activityType = settings.discordActivityType
		val browsingKey = "browsing:$labelResId:$activityType:$appId"
		val label = context.getString(labelResId)

		_notificationState.value = DiscordNotificationState(
			isActive = true,
			statusLine = label,
		)
		DiscordPresenceService.start(context)

		scheduleActivityUpdate(
			activityKey = browsingKey,
			activity = Activity(
				applicationId = appId,
				name = appName,
				details = label,
				state = null,
				type = activityType,
				timestamps = Timestamps(
					start = sessionStartMillis,
				),
				assets = Assets(
					largeImage = appIcon,
					largeText = appName,
					smallImage = null,
					smallText = null,
				),
				buttons = null,
				metadata = null,
			),
		)
	}

	private fun ensureStoppedIfInactivePrefs() {
		val snapshot = session.currentSnapshot()
		if (snapshot.mode != DiscordPresenceSession.Mode.STOPPED || _notificationState.value.isActive) {
			stopSession(manual = false)
		}
	}

	private fun onActiveClientDegraded(sourceClient: KizzyRPC?, triggerRefresh: Boolean) {
		val latestToRestore: Pair<String, Activity>?
		synchronized(this) {
			if (sourceClient == null || rpc !== sourceClient) {
				return
			}
			deliveryTracker.markNeedsReconnect()
			if (!triggerRefresh || session.currentSnapshot().mode == DiscordPresenceSession.Mode.STOPPED) {
				return
			}
			latestToRestore = latestPublished
			if (latestToRestore != null && rpcUpdateJob?.isActive != true && recoveryJob?.isActive != true) {
				recoveryJob = coroutineScope.launch {
					delay(GATEWAY_RESUMED_RECOVERY_DELAY_MS)
					val currentLatest = synchronized(this@DiscordRpc) {
						if (rpc === sourceClient &&
							session.currentSnapshot().mode != DiscordPresenceSession.Mode.STOPPED &&
							rpcUpdateJob?.isActive != true
						) {
							latestPublished
						} else {
							null
						}
					}
					if (currentLatest != null) {
						scheduleActivityUpdate(currentLatest.first, currentLatest.second)
					}
				}
			}
		}
	}

	private fun scheduleActivityUpdate(activityKey: String, activity: Activity) {
		synchronized(this) {
			val clientIsConnected = rpc?.isRpcRunning() == true
			if (deliveryTracker.shouldSkipEnqueue(
					key = activityKey,
					isJobActive = rpcUpdateJob?.isActive == true,
					isClientConnected = clientIsConnected,
				)
			) {
				return
			}
			latestPublished = activityKey to activity
			val immediate = deliveryTracker.isImmediateUpdate(activityKey)
			deliveryTracker.onEnqueued(activityKey)
			val prevJob = rpcUpdateJob
			rpcUpdateJob = coroutineScope.launch {
				try {
					prevJob?.cancelAndJoin()
					if (immediate) {
						delay(CHAPTER_CHANGE_COALESCE_MS)
					} else {
						val debounceTime =
							deliveryTracker.lastConfirmedAtElapsedMs() + DEBOUNCE_TIMEOUT - SystemClock.elapsedRealtime()
						if (debounceTime > 0) {
							delay(debounceTime)
						}
					}
					val mappedActivity = activity.copy(
						assets = activity.assets?.let {
							it.copy(
								largeImage = it.largeImage?.toMediaProxyUrl(),
								smallImage = it.smallImage?.toMediaProxyUrl(),
							)
						},
					)
					val sent = sendWithRecovery(mappedActivity)
					if (sent) {
						deliveryTracker.onConfirmed(activityKey, SystemClock.elapsedRealtime())
					} else {
						deliveryTracker.onSendAborted(activityKey)
					}
				} catch (e: CancellationException) {
					deliveryTracker.onSendAborted(activityKey)
					throw e
				} catch (e: Throwable) {
					deliveryTracker.onSendAborted(activityKey)
					e.printStackTraceDebug("DiscordRpc::scheduleActivityUpdate")
				}
			}
		}
	}

	private suspend fun sendWithRecovery(mappedActivity: Activity): Boolean {
		if (!settings.isDiscordRpcEnabled) {
			return false
		}
		val token = settings.discordToken ?: return false

		val needsFresh = deliveryTracker.consumeNeedsReconnect()
		var client = if (needsFresh) {
			recreateRpcClient(token)
		} else {
			getOrCreateRpcClient(token)
		} ?: return false

		if (sendOnceWithTimeout(client, mappedActivity)) {
			return true
		}

		// Recreate once if KizzyRPC hung after a silent disconnect or RESUMED state.
		client = recreateRpcClient(token, expectedOldClient = client) ?: return false
		return sendOnceWithTimeout(client, mappedActivity)
	}

	private suspend fun sendOnceWithTimeout(client: KizzyRPC, mappedActivity: Activity): Boolean {
		return try {
			withTimeoutOrNull(RPC_SEND_TIMEOUT_MS) {
				client.updateRPC(
					activity = mappedActivity,
					status = STATUS_ONLINE,
					since = mappedActivity.timestamps?.start ?: System.currentTimeMillis(),
				)
				true
			} ?: false
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			e.printStackTraceDebug("DiscordRpc::sendOnceWithTimeout")
			false
		}
	}

	private suspend fun String.toMediaProxyUrl(): String? {
		val rawUrl = this
		if (repository.isMediaProxyUrl(rawUrl)) {
			return rawUrl
		}
		mpCache[rawUrl]?.let {
			return it
		}
		return try {
			withTimeoutOrNull(MEDIA_PROXY_TIMEOUT_MS) {
				repository.getMediaProxyUrl(rawUrl)
			}?.also { url ->
				mpCache[rawUrl] = url
			}
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			e.printStackTraceDebug("DiscordRpc::toMediaProxyUrl")
			null
		}
	}

	private fun getOrCreateRpcClient(token: String): KizzyRPC? {
		var replacedRpc: KizzyRPC? = null
		val client = synchronized(this) {
			if (!settings.isDiscordRpcEnabled) {
				return@synchronized null
			}
			val currentToken = settings.discordToken ?: return@synchronized null
			rpc?.let { existing ->
				if (activeToken == currentToken) {
					return@synchronized existing
				}
			}
			replacedRpc = rpc
			deliveryTracker.reset()
			val logger = GatewayLogger()
			KizzyRPC(currentToken, logger).also {
				logger.owner = it
				rpc = it
				activeToken = currentToken
			}
		}
		closeClientAsync(replacedRpc, "DiscordRpc::closeReplacedRPC")
		return client
	}

	private fun recreateRpcClient(token: String, expectedOldClient: KizzyRPC? = null): KizzyRPC? {
		var oldClient: KizzyRPC? = null
		val freshClient = synchronized(this) {
			if (!settings.isDiscordRpcEnabled) {
				return@synchronized null
			}
			val currentToken = settings.discordToken ?: return@synchronized null
			val current = rpc
			if (expectedOldClient != null && current != null && current !== expectedOldClient && activeToken == currentToken) {
				return@synchronized current
			}
			oldClient = current
			val logger = GatewayLogger()
			KizzyRPC(currentToken, logger).also {
				logger.owner = it
				rpc = it
				activeToken = currentToken
			}
		}
		closeClientAsync(oldClient, "DiscordRpc::closeStaleRPC")
		return freshClient
	}

	private fun closeClientAsync(client: KizzyRPC?, tag: String) {
		if (client == null) {
			return
		}
		coroutineScope.launch {
			runCatchingCancellable {
				client.closeRPC()
			}.onFailure {
				it.printStackTraceDebug(tag)
			}
		}
	}

	private fun String.truncateUtf8Bytes(maxBytes: Int): String {
		if (utf8Size() <= maxBytes) return this
		var end = length
		while (end > 0 && substring(0, end).utf8Size() > maxBytes - 1) {
			end--
		}
		return if (end > 0) substring(0, end) + "…" else ""
	}
}
