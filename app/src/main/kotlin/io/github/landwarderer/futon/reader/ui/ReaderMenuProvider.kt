package io.github.landwarderer.futon.reader.ui

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import io.github.landwarderer.futon.R
import io.github.landwarderer.futon.core.nav.AppRouter

class ReaderMenuProvider(
	private val viewModel: ReaderViewModel,
	private val router: AppRouter,
) : MenuProvider {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_reader, menu)
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
		return when (menuItem.itemId) {
			R.id.action_ai_recap -> {
				val manga = viewModel.getMangaOrNull() ?: return false
				val chapterId = viewModel.getCurrentState()?.chapterId ?: 0L
				router.showAiRecapSheet(manga, chapterId)
				true
			}

			R.id.action_info -> {
				// TODO
				true
			}

			else -> false
		}
	}
}
