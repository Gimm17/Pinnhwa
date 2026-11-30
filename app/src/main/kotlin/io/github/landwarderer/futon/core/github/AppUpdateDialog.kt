package io.github.landwarderer.futon.core.github

import android.app.Dialog
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.prefs.AppSettings
import io.github.landwarderer.futon.core.util.ext.printStackTraceDebug
import io.github.landwarderer.futon.core.util.ext.withArgs
import io.github.landwarderer.futon.databinding.DialogAppUpdateBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class AppUpdateDialog : DialogFragment() {

	@Inject
	lateinit var appUpdateRepository: AppUpdateRepository

	@Inject
	lateinit var settings: AppSettings

	private var binding: DialogAppUpdateBinding? = null
	private var downloadJob: Job? = null

	override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
		val version = arguments?.let {
			BundleCompat.getParcelable(it, ARG_VERSION, AppVersion::class.java)
		} ?: return super.onCreateDialog(savedInstanceState)

		val viewBinding = DialogAppUpdateBinding.inflate(layoutInflater)
		binding = viewBinding

		val ctx = requireContext()
		val sizeText = if (version.apkSize > 0L) {
			Formatter.formatShortFileSize(ctx, version.apkSize)
		} else {
			"APK"
		}
		viewBinding.textViewMeta.text = getString(R.string.update_version_info_fmt, version.name, sizeText)
		viewBinding.textViewNotes.text = version.description.ifBlank { getString(R.string.update_no_changelog) }

		val builder = MaterialAlertDialogBuilder(ctx)
			.setTitle(R.string.update_available_title)
			.setView(viewBinding.root)
			.setPositiveButton(R.string.update_now, null)
			.setNegativeButton(R.string.update_later, null)

		if (version.url.isNotBlank()) {
			builder.setNeutralButton(R.string.update_open_github) { _, _ ->
				runCatching {
					startActivity(Intent(Intent.ACTION_VIEW, version.url.toUri()))
				}
			}
		}
		return builder.create()
	}

	override fun onStart() {
		super.onStart()
		val alertDialog = dialog as? AlertDialog ?: return
		val version = arguments?.let {
			BundleCompat.getParcelable(it, ARG_VERSION, AppVersion::class.java)
		} ?: return

		alertDialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
			startDownload(version, alertDialog)
		}
		alertDialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setOnClickListener {
			val active = downloadJob
			if (active != null && active.isActive) {
				active.cancel()
			} else {
				settings.appUpdateSnoozedVersion = version.name
				settings.appUpdateSnoozeUntil = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)
				dismiss()
			}
		}
	}

	override fun onDestroyView() {
		downloadJob?.cancel()
		downloadJob = null
		binding = null
		super.onDestroyView()
	}

	private fun startDownload(version: AppVersion, alertDialog: AlertDialog) {
		if (downloadJob?.isActive == true) return
		val ctx = context ?: return
		val viewBinding = binding ?: return

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
			viewBinding.textViewStatus.isVisible = true
			viewBinding.textViewStatus.setText(R.string.update_permission_required)
			runCatching {
				startActivity(
					Intent(
						Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
						Uri.parse("package:${ctx.packageName}"),
					),
				)
			}
			return
		}

		isCancelable = false
		alertDialog.getButton(DialogInterface.BUTTON_POSITIVE)?.isEnabled = false
		alertDialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setText(android.R.string.cancel)
		viewBinding.progressBar.isVisible = true
		viewBinding.progressBar.isIndeterminate = true
		viewBinding.textViewStatus.isVisible = true
		viewBinding.textViewStatus.setText(R.string.update_downloading)

		downloadJob = lifecycleScope.launch {
			try {
				val apkFile = appUpdateRepository.downloadApk(version) { downloaded, total ->
					viewBinding.root.post {
						val currentBinding = binding ?: return@post
						val currentCtx = context ?: return@post
						if (total > 0L) {
							val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
							currentBinding.progressBar.isIndeterminate = false
							currentBinding.progressBar.setProgressCompat(pct, true)
							currentBinding.textViewStatus.text = currentCtx.getString(
								R.string.update_downloading_progress,
								pct,
								Formatter.formatShortFileSize(currentCtx, downloaded),
								Formatter.formatShortFileSize(currentCtx, total),
							)
						} else {
							currentBinding.progressBar.isIndeterminate = true
							currentBinding.textViewStatus.setText(R.string.update_downloading)
						}
					}
				}
				val installIntent = appUpdateRepository.createInstallIntent(apkFile)
				startActivity(installIntent)
				dismissAllowingStateLoss()
			} catch (e: CancellationException) {
				resetAfterStop(alertDialog, showStatus = false)
				throw e
			} catch (e: Throwable) {
				e.printStackTraceDebug()
				resetAfterStop(alertDialog, showStatus = true)
				binding?.textViewStatus?.text = getString(
					R.string.update_download_failed,
					e.localizedMessage ?: e.javaClass.simpleName,
				)
			}
		}
	}

	private fun resetAfterStop(alertDialog: AlertDialog, showStatus: Boolean) {
		isCancelable = true
		alertDialog.getButton(DialogInterface.BUTTON_POSITIVE)?.isEnabled = true
		alertDialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setText(R.string.update_later)
		binding?.progressBar?.isVisible = false
		binding?.textViewStatus?.isVisible = showStatus
	}

	companion object {

		private const val TAG = "AppUpdateDialog"
		private const val ARG_VERSION = "version"

		fun show(fm: FragmentManager, version: AppVersion) {
			if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) {
				return
			}
			AppUpdateDialog().withArgs(1) {
				putParcelable(ARG_VERSION, version)
			}.show(fm, TAG)
		}
	}
}
