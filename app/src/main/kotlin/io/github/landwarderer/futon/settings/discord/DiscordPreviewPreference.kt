package io.github.landwarderer.futon.settings.discord

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import io.github.landwarderer.futon.R

class DiscordPreviewPreference @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : Preference(context, attrs) {

	private var activityType: Int = 3
	private var isRpcEnabled: Boolean = false
	private var tokenState: TokenState = TokenState.EMPTY

	init {
		layoutResource = R.layout.pref_discord_preview
		isSelectable = false
		isPersistent = false
	}

	fun updatePreview(
		enabled: Boolean,
		type: Int,
		state: TokenState,
	) {
		isRpcEnabled = enabled
		activityType = type
		tokenState = state
		notifyChanged()
	}

	override fun onBindViewHolder(holder: PreferenceViewHolder) {
		super.onBindViewHolder(holder)
		val root = holder.itemView
		val headerView = root.findViewById<TextView>(R.id.textPreviewHeader)
		val statusView = root.findViewById<TextView>(R.id.textPreviewStatus)
		val appName = context.getString(R.string.discord_rpc_app_name)
		headerView?.text = if (activityType == 0) {
			context.getString(R.string.discord_preview_header_playing, appName)
		} else {
			context.getString(R.string.discord_preview_header_watching, appName)
		}
		if (statusView != null) {
			when {
				!isRpcEnabled -> {
					statusView.setText(R.string.discord_preview_status_disabled)
					statusView.setTextColor(Color.parseColor("#949BA4"))
				}
				tokenState == TokenState.VALID -> {
					statusView.setText(R.string.discord_preview_status_connected)
					statusView.setTextColor(Color.parseColor("#23A55A"))
				}
				tokenState == TokenState.CHECKING -> {
					statusView.setText(R.string.loading_)
					statusView.setTextColor(Color.parseColor("#F0B232"))
				}
				else -> {
					statusView.setText(R.string.discord_preview_status_disconnected)
					statusView.setTextColor(Color.parseColor("#F23F43"))
				}
			}
		}
		root.alpha = if (isRpcEnabled) 1f else 0.65f
	}
}
