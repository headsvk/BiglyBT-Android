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
import androidx.preference.PreferenceScreen
import androidx.recyclerview.widget.RecyclerView

/**
 * Detail pane of [com.biglybt.android.client.activity.SettingsActivityTV]
 * for one section of the full (core) settings. Sub-sections open in the same
 * pane, on its back stack.
 */
class AllSettingsFragmentTV : AllSettingsFragmentM() {

	override fun onCreateAdapter(
		preferenceScreen: PreferenceScreen
	): RecyclerView.Adapter<*> =
		TvPrefLayout.wrapAdapter(super.onCreateAdapter(preferenceScreen))

	override fun onCreateRecyclerView(
		inflater: LayoutInflater, parent: ViewGroup, savedInstanceState: Bundle?
	): RecyclerView =
		super.onCreateRecyclerView(inflater, parent, savedInstanceState).apply {
			// Change animations swap in a new row view, which drops d-pad focus
			itemAnimator = null
		}

	override fun onCreateLayoutManager(): RecyclerView.LayoutManager =
		TvPrefLayout.createLayoutManager(this)
}
