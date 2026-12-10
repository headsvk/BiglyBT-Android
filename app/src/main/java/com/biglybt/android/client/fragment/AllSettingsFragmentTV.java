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
package com.biglybt.android.client.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceScreen;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Detail pane of {@link com.biglybt.android.client.activity.SettingsActivityTV}
 * for one section of the full (core) settings. Sub-sections open in the same
 * pane, on its back stack.
 */
public class AllSettingsFragmentTV
	extends AllSettingsFragmentM
{
	@NonNull
	@Override
	protected RecyclerView.Adapter onCreateAdapter(
			@NonNull PreferenceScreen preferenceScreen) {
		return TvPrefLayout.wrapAdapter(super.onCreateAdapter(preferenceScreen));
	}

	@NonNull
	@Override
	public RecyclerView onCreateRecyclerView(@NonNull LayoutInflater inflater,
			@NonNull ViewGroup parent, @Nullable Bundle savedInstanceState) {
		RecyclerView rv = super.onCreateRecyclerView(inflater, parent,
				savedInstanceState);
		// Change animations swap in a new row view, which drops d-pad focus
		rv.setItemAnimator(null);
		return rv;
	}

	@NonNull
	@Override
	public RecyclerView.LayoutManager onCreateLayoutManager() {
		return TvPrefLayout.createLayoutManager(this);
	}
}
