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

import android.view.LayoutInflater;
import android.view.ViewGroup;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceScreen;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Detail pane of {@link com.biglybt.android.client.activity.SettingsActivityTV}
 * for the app's own settings. Shows either one top-level category of the
 * settings XML (nested screens of that category are listed in the navigation
 * pane instead), or one nested PreferenceScreen.
 */
public class SettingsFragmentTV
	extends SettingsFragmentM
{
	/** Index of the top-level category to show, or -1 for a nested screen */
	public static final String ARG_CATEGORY_INDEX = "categoryIndex";

	@Override
	public void setPreferenceScreen(PreferenceScreen preferenceScreen) {
		Bundle args = getArguments();
		int categoryIndex = args == null ? -1 : args.getInt(ARG_CATEGORY_INDEX, -1);
		if (preferenceScreen != null && categoryIndex >= 0) {
			keepOnlyCategory(preferenceScreen, categoryIndex);
		}
		super.setPreferenceScreen(preferenceScreen);
	}

	private static void keepOnlyCategory(@NonNull PreferenceScreen screen,
			int categoryIndex) {
		List<Preference> remove = new ArrayList<>();
		for (int i = 0, n = screen.getPreferenceCount(); i < n; i++) {
			Preference p = screen.getPreference(i);
			if (i != categoryIndex) {
				remove.add(p);
			} else if (p instanceof PreferenceGroup) {
				PreferenceGroup group = (PreferenceGroup) p;
				List<Preference> nested = new ArrayList<>();
				for (int j = 0, m = group.getPreferenceCount(); j < m; j++) {
					if (group.getPreference(j) instanceof PreferenceScreen) {
						nested.add(group.getPreference(j));
					}
				}
				for (Preference child : nested) {
					group.removePreference(child);
				}
				if (p instanceof PreferenceCategory) {
					// The pane title already names the category
					p.setTitle(null);
				}
			}
		}
		for (Preference p : remove) {
			screen.removePreference(p);
		}
	}

	@Override
	public void onNavigateToScreen(PreferenceScreen preferenceScreen) {
		// Nested screens are reached from the navigation pane
	}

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
