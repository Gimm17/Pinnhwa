package io.github.landwarderer.futon.scrobbling.discord.ui

/**
 * Tracks continuous Discord Rich Presence session timing and browsing/reading state transitions.
 */
class DiscordPresenceSession(
	private val clock: () -> Long = System::currentTimeMillis,
) {

	enum class Mode {
		STOPPED,
		BROWSING,
		READING,
	}

	data class Snapshot(
		val mode: Mode,
		val sessionStartMillis: Long,
		val isManuallyStopped: Boolean,
		val browsingLabelResId: Int?,
	)

	private var mode: Mode = Mode.STOPPED
	private var sessionStartMillis: Long = 0L
	private var isManuallyStopped: Boolean = false
	private var browsingLabelResId: Int? = null

	@Synchronized
	fun onReading(isNsfwBlocked: Boolean, fallbackBrowsingLabelResId: Int): Snapshot {
		isManuallyStopped = false
		ensureSessionStarted()
		if (isNsfwBlocked) {
			mode = Mode.BROWSING
			browsingLabelResId = fallbackBrowsingLabelResId
		} else {
			mode = Mode.READING
			browsingLabelResId = null
		}
		return currentSnapshotLocked()
	}

	@Synchronized
	fun onBrowsing(labelResId: Int): Snapshot? {
		if (isManuallyStopped) {
			return null
		}
		ensureSessionStarted()
		mode = Mode.BROWSING
		browsingLabelResId = labelResId
		return currentSnapshotLocked()
	}

	@Synchronized
	fun onSettingsEnabledOrChanged(): Snapshot {
		isManuallyStopped = false
		return currentSnapshotLocked()
	}

	@Synchronized
	fun onStop(manual: Boolean): Snapshot {
		mode = Mode.STOPPED
		sessionStartMillis = 0L
		isManuallyStopped = manual
		browsingLabelResId = null
		return currentSnapshotLocked()
	}

	@Synchronized
	fun currentSnapshot(): Snapshot = currentSnapshotLocked()

	private fun ensureSessionStarted() {
		if (sessionStartMillis == 0L) {
			sessionStartMillis = clock()
		}
	}

	private fun currentSnapshotLocked() = Snapshot(
		mode = mode,
		sessionStartMillis = sessionStartMillis,
		isManuallyStopped = isManuallyStopped,
		browsingLabelResId = browsingLabelResId,
	)
}

/**
 * Tracks confirmed vs in-flight Discord Gateway updates so rapid transitions never suppress a new
 * title/screen, and broken/resumed sockets trigger immediate reconnection.
 */
class DiscordRpcDeliveryTracker {

	private var confirmedKey: String? = null
	private var confirmedAtElapsedMs: Long = 0L
	private var inFlightKey: String? = null
	private var needsReconnect: Boolean = false

	@Synchronized
	fun shouldSkipEnqueue(key: String, isJobActive: Boolean, isClientConnected: Boolean): Boolean {
		if (isJobActive && inFlightKey == key) {
			return true
		}
		if (needsReconnect || !isClientConnected) {
			return false
		}
		return confirmedAtElapsedMs > 0L &&
			confirmedKey == key &&
			(!isJobActive || inFlightKey == null)
	}

	@Synchronized
	fun isImmediateUpdate(key: String): Boolean {
		return needsReconnect || confirmedAtElapsedMs == 0L || confirmedKey != key
	}

	@Synchronized
	fun onEnqueued(key: String) {
		inFlightKey = key
	}

	@Synchronized
	fun onConfirmed(key: String, elapsedMs: Long) {
		confirmedKey = key
		confirmedAtElapsedMs = elapsedMs
		if (inFlightKey == key) {
			inFlightKey = null
		}
		needsReconnect = false
	}

	@Synchronized
	fun onSendAborted(key: String) {
		if (inFlightKey == key) {
			inFlightKey = null
		}
	}

	@Synchronized
	fun consumeNeedsReconnect(): Boolean {
		val needed = needsReconnect
		needsReconnect = false
		return needed
	}

	@Synchronized
	fun markNeedsReconnect() {
		needsReconnect = true
	}

	@Synchronized
	fun lastConfirmedAtElapsedMs(): Long = confirmedAtElapsedMs

	@Synchronized
	fun reset() {
		confirmedKey = null
		confirmedAtElapsedMs = 0L
		inFlightKey = null
		needsReconnect = false
	}
}
