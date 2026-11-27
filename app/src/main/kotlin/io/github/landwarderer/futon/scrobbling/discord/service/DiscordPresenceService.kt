package io.github.landwarderer.futon.scrobbling.discord.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.util.ext.printStackTraceDebug
import io.github.landwarderer.futon.main.ui.MainActivity
import io.github.landwarderer.futon.scrobbling.discord.ui.DiscordNotificationState
import io.github.landwarderer.futon.scrobbling.discord.ui.DiscordRpc
import javax.inject.Inject

/**
 * Silent foreground service that keeps the Discord Gateway WebSocket alive across app switches
 * and disconnects cleanly when the user taps Stop or swipes Pinnhwa from Recents.
 */
@AndroidEntryPoint
class DiscordPresenceService : Service() {

	@Inject
	lateinit var discordRpc: DiscordRpc

	private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var collectorJob: Job? = null

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onCreate() {
		super.onCreate()
		createNotificationChannel()
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		if (intent?.action == ACTION_STOP) {
			discordRpc.stopSession(manual = true)
			ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
			stopSelf()
			return START_NOT_STICKY
		}

		// Start foreground immediately before collecting asynchronous state updates.
		val initialState = discordRpc.notificationState.value
		startForegroundCompat(buildNotification(initialState))

		if (!initialState.isActive) {
			ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
			stopSelf()
			return START_NOT_STICKY
		}

		if (collectorJob?.isActive != true) {
			collectorJob = serviceScope.launch {
				val notificationManager = getSystemService(NotificationManager::class.java)
				discordRpc.notificationState.drop(1).collect { state ->
					if (state.isActive) {
						notificationManager?.notify(NOTIFICATION_ID, buildNotification(state))
					} else {
						ServiceCompat.stopForeground(this@DiscordPresenceService, ServiceCompat.STOP_FOREGROUND_REMOVE)
						stopSelf()
					}
				}
			}
		}

		return START_NOT_STICKY
	}

	override fun onTaskRemoved(rootIntent: Intent?) {
		discordRpc.stopSession(manual = false)
		ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
		stopSelf()
		super.onTaskRemoved(rootIntent)
	}

	override fun onDestroy() {
		collectorJob?.cancel()
		collectorJob = null
		serviceScope.cancel()
		super.onDestroy()
	}

	private fun startForegroundCompat(notification: Notification) {
		val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
		} else {
			0
		}
		ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
	}

	private fun createNotificationChannel() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
			return
		}
		val manager = getSystemService(NotificationManager::class.java) ?: return
		val channel = NotificationChannel(
			CHANNEL_ID,
			getString(R.string.discord_presence_channel_name),
			NotificationManager.IMPORTANCE_LOW,
		).apply {
			setShowBadge(false)
			setSound(null, null)
			enableVibration(false)
		}
		manager.createNotificationChannel(channel)
	}

	private fun buildNotification(state: DiscordNotificationState): Notification {
		val launchIntent = Intent(this, MainActivity::class.java).apply {
			flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
		}
		val contentPendingIntent = PendingIntent.getActivity(
			this,
			0,
			launchIntent,
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)

		val stopIntent = Intent(this, DiscordPresenceService::class.java).apply {
			action = ACTION_STOP
		}
		val stopPendingIntent = PendingIntent.getService(
			this,
			1,
			stopIntent,
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)

		val contentText = state.statusLine.ifBlank {
			getString(R.string.discord_state_browsing_library)
		}

		return NotificationCompat.Builder(this, CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_discord)
			.setContentTitle(getString(R.string.discord_presence_notif_title))
			.setContentText(contentText)
			.setContentIntent(contentPendingIntent)
			.setOngoing(true)
			.setSilent(true)
			.setOnlyAlertOnce(true)
			.setCategory(NotificationCompat.CATEGORY_SERVICE)
			.setPriority(NotificationCompat.PRIORITY_LOW)
			.addAction(0, getString(R.string.discord_presence_stop), stopPendingIntent)
			.build()
	}

	companion object {
		private const val CHANNEL_ID = "discord_rpc_presence"
		private const val NOTIFICATION_ID = 20481
		private const val ACTION_STOP = "io.github.landwarderer.futon.action.STOP_DISCORD_PRESENCE"

		fun start(context: Context) {
			runCatching {
				ContextCompat.startForegroundService(
					context,
					Intent(context, DiscordPresenceService::class.java),
				)
			}.onFailure {
				it.printStackTraceDebug("DiscordPresenceService::start")
			}
		}

		fun stop(context: Context) {
			runCatching {
				context.stopService(Intent(context, DiscordPresenceService::class.java))
			}.onFailure {
				it.printStackTraceDebug("DiscordPresenceService::stop")
			}
		}
	}
}
