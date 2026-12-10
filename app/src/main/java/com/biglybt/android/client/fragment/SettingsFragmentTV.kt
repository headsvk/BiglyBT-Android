/*
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place - Suite 330, Boston, MA  02111-1307, USA.
 */
package com.biglybt.android.client.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.recyclerview.widget.RecyclerView

/**
 * Detail pane of [com.biglybt.android.client.activity.SettingsActivityTV]
 * for the app's own settings. Shows either one top-level category of the
 * settings XML (nested screens of that category are listed in the navigation
 * pane instead), or one nested PreferenceScreen.
 */
open class SettingsFragmentTV : SettingsFragmentM() {

	override fun setPreferenceScreen(preferenceScreen: PreferenceScreen?) {
		val args = arguments
		val categoryIndex = if (args == null) -1 else args.getInt(ARG_CATEGORY_INDEX, -1)
		if (preferenceScreen != null && categoryIndex >= 0) {
			keepOnlyCategory(preferenceScreen, categoryIndex)
		}
		super.setPreferenceScreen(preferenceScreen)
	}

	override fun onNavigateToScreen(preferenceScreen: PreferenceScreen) {
		// Nested screens are reached from the navigation pane
	}

	override fun onCreateAdapter(
		preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> {
		return TvPrefLayout.wrapAdapter(super.onCreateAdapter(preferenceScreen))
	}

	override fun onCreateRecyclerView(inflater: LayoutInflater,
		parent: ViewGroup, savedInstanceState: Bundle?): RecyclerView {
		val rv = super.onCreateRecyclerView(inflater, parent,
			savedInstanceState)
		// Change animations swap in a new row view, which drops d-pad focus
		rv.itemAnimator = null
		return rv
	}

	override fun onCreateLayoutManager(): RecyclerView.LayoutManager {
		return TvPrefLayout.createLayoutManager(this)
	}

	companion object {
		/** Index of the top-level category to show, or -1 for a nested screen */
		const val ARG_CATEGORY_INDEX = "categoryIndex"

		private fun keepOnlyCategory(screen: PreferenceScreen, categoryIndex: Int) {
			val remove = ArrayList<Preference>()
			for (i in 0 until screen.preferenceCount) {
				val p = screen.getPreference(i)
				if (i != categoryIndex) {
					remove.add(p)
				} else if (p is PreferenceGroup) {
					val nested = ArrayList<Preference>()
					for (j in 0 until p.preferenceCount) {
						if (p.getPreference(j) is PreferenceScreen) {
							nested.add(p.getPreference(j))
						}
					}
					for (child in nested) {
						p.removePreference(child)
					}
					if (p is PreferenceCategory) {
						// The pane title already names the category
						p.title = null
					}
				}
			}
			for (p in remove) {
				screen.removePreference(p)
			}
		}
	}
}
