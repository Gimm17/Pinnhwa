package io.github.landwarderer.futon.details.ui

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.snackbar.Snackbar
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.alternatives.ui.MangaUnavailableDialog
import io.github.landwarderer.futon.core.exceptions.CloudFlareProtectedException
import io.github.landwarderer.futon.core.exceptions.UnsupportedSourceException
import io.github.landwarderer.futon.core.exceptions.resolve.ErrorObserver
import io.github.landwarderer.futon.core.exceptions.resolve.ExceptionResolver
import io.github.landwarderer.futon.core.model.isLocal
import io.github.landwarderer.futon.core.nav.router
import io.github.landwarderer.futon.core.prefs.SourceSettings
import io.github.landwarderer.futon.core.util.ext.findCloudFlareException
import io.github.landwarderer.futon.core.util.ext.getDisplayMessage
import io.github.landwarderer.futon.core.util.ext.isNetworkError
import io.github.landwarderer.futon.core.util.ext.isSerializable
import io.github.landwarderer.futon.core.util.ext.isSourceOrMangaUnavailable
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.exception.ParseException
import org.koitharu.kotatsu.parsers.model.Manga

class DetailsErrorObserver(
	override val activity: DetailsActivity,
	private val viewModel: DetailsViewModel,
	private val resolver: ExceptionResolver?,
) : ErrorObserver(
	activity.viewBinding.scrollView, null, resolver,
	{ isResolved ->
		if (isResolved) {
			viewModel.reload()
		}
	},
) {

	private var unavailableDialog: MangaUnavailableDialog? = null

	init {
		// The prompt is an activity-hosted dialog, so it has to go down with the activity.
		activity.lifecycle.addObserver(
			object : DefaultLifecycleObserver {
				override fun onDestroy(owner: LifecycleOwner) {
					unavailableDialog?.dismiss()
					unavailableDialog = null
				}
			},
		)
	}

	private var isAutoResolveAttempted = false

	override suspend fun emit(value: Throwable) {
		// A title whose source is gone/down/broken (404, 521, missing source, SSL, dead host) is a
		// dead end, so offer automatic or manual migration while keeping reading history.
		val missingManga = viewModel.getMangaOrNull()?.takeIf { !it.isLocal && value.isSourceOrMangaUnavailable() }
		if (missingManga != null && showUnavailableDialog(missingManga)) {
			return
		}
		// Opening a manga is an explicit user action, so a silent captcha solve is appropriate. Only once per
		// screen: if the source is still protected after that, the snackbar with the manual "Solve" follows.
		val cf = value.findCloudFlareException()
		if (
			cf is CloudFlareProtectedException &&
			resolver != null &&
			!isAutoResolveAttempted &&
			!SourceSettings(host.context, cf.source).isCaptchaAutoResolveDisabled
		) {
			isAutoResolveAttempted = true
			if (resolver.resolve(cf, tryAutoResolve = true)) {
				viewModel.reload()
				return
			}
		}
		val snackbar = Snackbar.make(host, value.getDisplayMessage(host.context.resources), Snackbar.LENGTH_SHORT)
		snackbar.setAnchorView(activity.viewBinding.containerBottomSheet)
		if (value is NotFoundException || value is UnsupportedSourceException) {
			snackbar.duration = Snackbar.LENGTH_INDEFINITE
		}
		when {
			canResolve(value) -> {
				snackbar.setAction(ExceptionResolver.getResolveStringId(value)) {
					resolve(value)
				}
			}

			value is ParseException -> {
				val router = router()
				if (router != null && value.isSerializable()) {
					snackbar.setAction(R.string.details) {
						router.showErrorDialog(value)
					}
				}
			}

			value.isNetworkError() -> {
				snackbar.setAction(R.string.try_again) {
					viewModel.reload()
				}
			}
		}
		snackbar.show()
	}

	/**
	 * @return `true` if the prompt is on screen and the caller should not show anything else.
	 * A dialog that is already up is left alone: reloads re-emit the same error.
	 */
	private fun showUnavailableDialog(manga: Manga): Boolean {
		if (unavailableDialog?.isShowing == true) {
			return true
		}
		if (activity.isDestroyed || activity.isFinishing) {
			return false
		}
		val router = activity.router
		unavailableDialog = MangaUnavailableDialog.Builder(activity, manga)
			.setOnAutoReplaceClickListener {
				Snackbar.make(host, R.string.auto_fix_searching, Snackbar.LENGTH_LONG).show()
				viewModel.autoReplaceSource()
			}
			.setOnAlternativesClickListener { router.openAlternatives(manga) }
			.create()
			.also { it.show() }
		return true
	}
}
