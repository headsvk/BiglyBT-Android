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

import android.content.Context;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.biglybt.android.client.R;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * TV presentation helpers for preference screens shown in the detail pane of
 * {@link com.biglybt.android.client.activity.SettingsActivityTV}:
 * <ul>
 * <li>Disabled preferences stay focusable, so a d-pad user can browse past
 * them (Android does not let disabled views take focus). They still look
 * disabled and can't be changed.</li>
 * <li>Two columns, with categories spanning both, to use the width of a TV
 * screen instead of a long phone-style list.</li>
 * </ul>
 */
public final class TvPrefLayout
{
	private static final int COLUMNS = 2;

	private TvPrefLayout() {
	}

	@NonNull
	public static RecyclerView.Adapter<?> wrapAdapter(
			@NonNull RecyclerView.Adapter<?> inner) {
		return new FocusableDisabledAdapter(inner);
	}

	@NonNull
	public static RecyclerView.LayoutManager createLayoutManager(
			@NonNull PreferenceFragmentCompat fragment) {
		GridLayoutManager glm = new GridLayoutManager(fragment.requireContext(),
				COLUMNS);
		glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
			@Override
			public int getSpanSize(int position) {
				RecyclerView rv = fragment.getListView();
				RecyclerView.Adapter<?> adapter = rv == null ? null : rv.getAdapter();
				if (adapter instanceof FocusableDisabledAdapter
						&& ((FocusableDisabledAdapter) adapter).isFullWidth(fragment,
								position)) {
					return COLUMNS;
				}
				return 1;
			}
		});
		return glm;
	}

	private static final class FocusableDisabledAdapter
		extends RecyclerView.Adapter<RecyclerView.ViewHolder>
		implements PreferenceGroup.PreferencePositionCallback
	{
		@NonNull
		private final RecyclerView.Adapter<RecyclerView.ViewHolder> inner;

		/** Adapter positions of rows that span all columns; null = recompute */
		private Set<Integer> fullWidthPositions;

		@SuppressWarnings("unchecked")
		FocusableDisabledAdapter(@NonNull RecyclerView.Adapter<?> inner) {
			this.inner = (RecyclerView.Adapter<RecyclerView.ViewHolder>) inner;
			setHasStableIds(inner.hasStableIds());
			inner.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
				@Override
				public void onChanged() {
					fullWidthPositions = null;
					notifyDataSetChanged();
				}

				@Override
				public void onItemRangeChanged(int positionStart, int itemCount) {
					notifyItemRangeChanged(positionStart, itemCount);
				}

				@Override
				public void onItemRangeChanged(int positionStart, int itemCount,
						Object payload) {
					notifyItemRangeChanged(positionStart, itemCount, payload);
				}

				@Override
				public void onItemRangeInserted(int positionStart, int itemCount) {
					fullWidthPositions = null;
					notifyItemRangeInserted(positionStart, itemCount);
				}

				@Override
				public void onItemRangeRemoved(int positionStart, int itemCount) {
					fullWidthPositions = null;
					notifyItemRangeRemoved(positionStart, itemCount);
				}

				@Override
				public void onItemRangeMoved(int fromPosition, int toPosition,
						int itemCount) {
					fullWidthPositions = null;
					if (itemCount == 1) {
						notifyItemMoved(fromPosition, toPosition);
					} else {
						notifyDataSetChanged();
					}
				}
			});
		}

		boolean isFullWidth(@NonNull PreferenceFragmentCompat fragment,
				int position) {
			if (fullWidthPositions == null) {
				Set<Integer> set = new HashSet<>();
				PreferenceGroup screen = fragment.getPreferenceScreen();
				if (screen != null) {
					collectCategories(screen, set);
				}
				fullWidthPositions = set;
			}
			return fullWidthPositions.contains(position);
		}

		private void collectCategories(@NonNull PreferenceGroup group,
				@NonNull Set<Integer> out) {
			for (int i = 0, n = group.getPreferenceCount(); i < n; i++) {
				Preference p = group.getPreference(i);
				if (!p.isVisible()) {
					continue;
				}
				if (p instanceof PreferenceCategory) {
					int pos = getPreferenceAdapterPosition(p);
					if (pos >= 0) {
						out.add(pos);
					}
					collectCategories((PreferenceGroup) p, out);
				}
			}
		}

		@NonNull
		@Override
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull
		android.view.ViewGroup parent, int viewType) {
			return inner.onCreateViewHolder(parent, viewType);
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
				int position) {
			boolean hadFocus = holder.itemView.hasFocus();
			inner.onBindViewHolder(holder, position);
			keepFocusable(holder.itemView, hadFocus);
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
				int position, @NonNull List<Object> payloads) {
			boolean hadFocus = holder.itemView.hasFocus();
			inner.onBindViewHolder(holder, position, payloads);
			keepFocusable(holder.itemView, hadFocus);
		}

		/**
		 * Preference binding disables the whole row (and Android won't focus a
		 * disabled view). Re-enable just the row container so it can take focus;
		 * its children stay disabled, so it still looks disabled, and
		 * Preference#performClick ignores clicks on disabled preferences.
		 */
		private static void keepFocusable(@NonNull View itemView,
				boolean hadFocus) {
			// Selectable preferences are bound focusable; categories are not.
			if (!itemView.isEnabled() && itemView.isFocusable()) {
				itemView.setEnabled(true);
				itemView.setOnClickListener(v -> {
					Context context = v.getContext();
					Toast.makeText(context, R.string.pref_disabled_hint,
							Toast.LENGTH_SHORT).show();
				});
			}
			if (hadFocus && !itemView.hasFocus() && itemView.isFocusable()) {
				itemView.requestFocus();
			}
		}

		@Override
		public int getItemCount() {
			return inner.getItemCount();
		}

		@Override
		public int getItemViewType(int position) {
			return inner.getItemViewType(position);
		}

		@Override
		public long getItemId(int position) {
			return inner.getItemId(position);
		}

		@Override
		public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
			inner.onViewRecycled(holder);
		}

		@Override
		public void onViewAttachedToWindow(
				@NonNull RecyclerView.ViewHolder holder) {
			inner.onViewAttachedToWindow(holder);
		}

		@Override
		public void onViewDetachedFromWindow(
				@NonNull RecyclerView.ViewHolder holder) {
			inner.onViewDetachedFromWindow(holder);
		}

		@Override
		public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
			inner.onAttachedToRecyclerView(recyclerView);
		}

		@Override
		public void onDetachedFromRecyclerView(
				@NonNull RecyclerView recyclerView) {
			inner.onDetachedFromRecyclerView(recyclerView);
		}

		@Override
		public int getPreferenceAdapterPosition(@NonNull String key) {
			return inner instanceof PreferenceGroup.PreferencePositionCallback
					? ((PreferenceGroup.PreferencePositionCallback) inner).getPreferenceAdapterPosition(
							key)
					: RecyclerView.NO_POSITION;
		}

		@Override
		public int getPreferenceAdapterPosition(@NonNull Preference preference) {
			return inner instanceof PreferenceGroup.PreferencePositionCallback
					? ((PreferenceGroup.PreferencePositionCallback) inner).getPreferenceAdapterPosition(
							preference)
					: RecyclerView.NO_POSITION;
		}
	}
}
