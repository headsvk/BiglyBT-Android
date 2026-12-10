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

import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.biglybt.android.client.R

/**
 * TV presentation helpers for preference screens shown in the detail pane of
 * [com.biglybt.android.client.activity.SettingsActivityTV]:
 *
 *  * Disabled preferences stay focusable, so a d-pad user can browse past
 *    them (Android does not let disabled views take focus). They still look
 *    disabled and can't be changed.
 *  * Two columns, with categories spanning both, to use the width of a TV
 *    screen instead of a long phone-style list.
 */
object TvPrefLayout {
	private const val COLUMNS = 2

	@JvmStatic
	fun wrapAdapter(inner: RecyclerView.Adapter<*>): RecyclerView.Adapter<*> {
		return FocusableDisabledAdapter(inner)
	}

	@JvmStatic
	fun createLayoutManager(
		fragment: PreferenceFragmentCompat): RecyclerView.LayoutManager {
		val glm = GridLayoutManager(fragment.requireContext(), COLUMNS)
		glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
			override fun getSpanSize(position: Int): Int {
				val rv: RecyclerView? = fragment.listView
				val adapter: RecyclerView.Adapter<*>? = rv?.adapter
				if (adapter is FocusableDisabledAdapter
					&& adapter.isFullWidth(fragment, position)) {
					return COLUMNS
				}
				return 1
			}
		}
		return glm
	}

	private class FocusableDisabledAdapter @Suppress("UNCHECKED_CAST") constructor(
		inner: RecyclerView.Adapter<*>)
		: RecyclerView.Adapter<RecyclerView.ViewHolder>(),
		PreferenceGroup.PreferencePositionCallback {
		private val inner = inner as RecyclerView.Adapter<RecyclerView.ViewHolder>

		/** Adapter positions of rows that span all columns; null = recompute */
		private var fullWidthPositions: Set<Int>? = null

		init {
			setHasStableIds(inner.hasStableIds())
			inner.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
				override fun onChanged() {
					fullWidthPositions = null
					notifyDataSetChanged()
				}

				override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
					notifyItemRangeChanged(positionStart, itemCount)
				}

				override fun onItemRangeChanged(positionStart: Int, itemCount: Int,
					payload: Any?) {
					notifyItemRangeChanged(positionStart, itemCount, payload)
				}

				override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
					fullWidthPositions = null
					notifyItemRangeInserted(positionStart, itemCount)
				}

				override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
					fullWidthPositions = null
					notifyItemRangeRemoved(positionStart, itemCount)
				}

				override fun onItemRangeMoved(fromPosition: Int, toPosition: Int,
					itemCount: Int) {
					fullWidthPositions = null
					if (itemCount == 1) {
						notifyItemMoved(fromPosition, toPosition)
					} else {
						notifyDataSetChanged()
					}
				}
			})
		}

		fun isFullWidth(fragment: PreferenceFragmentCompat, position: Int): Boolean {
			var positions = fullWidthPositions
			if (positions == null) {
				val set = HashSet<Int>()
				val screen: PreferenceGroup? = fragment.preferenceScreen
				if (screen != null) {
					collectCategories(screen, set)
				}
				positions = set
				fullWidthPositions = positions
			}
			return positions.contains(position)
		}

		private fun collectCategories(group: PreferenceGroup, out: MutableSet<Int>) {
			for (i in 0 until group.preferenceCount) {
				val p = group.getPreference(i)
				if (!p.isVisible) {
					continue
				}
				if (p is PreferenceCategory) {
					val pos = getPreferenceAdapterPosition(p)
					if (pos >= 0) {
						out.add(pos)
					}
					collectCategories(p, out)
				}
			}
		}

		override fun onCreateViewHolder(parent: ViewGroup,
			viewType: Int): RecyclerView.ViewHolder {
			return inner.onCreateViewHolder(parent, viewType)
		}

		override fun onBindViewHolder(holder: RecyclerView.ViewHolder,
			position: Int) {
			val hadFocus = holder.itemView.hasFocus()
			inner.onBindViewHolder(holder, position)
			keepFocusable(holder.itemView, hadFocus)
		}

		override fun onBindViewHolder(holder: RecyclerView.ViewHolder,
			position: Int, payloads: MutableList<Any>) {
			val hadFocus = holder.itemView.hasFocus()
			inner.onBindViewHolder(holder, position, payloads)
			keepFocusable(holder.itemView, hadFocus)
		}

		/**
		 * Preference binding disables the whole row (and Android won't focus a
		 * disabled view). Re-enable just the row container so it can take focus;
		 * its children stay disabled, so it still looks disabled, and
		 * Preference#performClick ignores clicks on disabled preferences.
		 */
		private fun keepFocusable(itemView: View, hadFocus: Boolean) {
			// Selectable preferences are bound focusable; categories are not.
			if (!itemView.isEnabled && itemView.isFocusable) {
				itemView.isEnabled = true
				itemView.setOnClickListener { v ->
					val context = v.context
					Toast.makeText(context, R.string.pref_disabled_hint,
						Toast.LENGTH_SHORT).show()
				}
			}
			if (hadFocus && !itemView.hasFocus() && itemView.isFocusable) {
				itemView.requestFocus()
			}
		}

		override fun getItemCount(): Int {
			return inner.itemCount
		}

		override fun getItemViewType(position: Int): Int {
			return inner.getItemViewType(position)
		}

		override fun getItemId(position: Int): Long {
			return inner.getItemId(position)
		}

		override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
			inner.onViewRecycled(holder)
		}

		override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
			inner.onViewAttachedToWindow(holder)
		}

		override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
			inner.onViewDetachedFromWindow(holder)
		}

		override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
			inner.onAttachedToRecyclerView(recyclerView)
		}

		override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
			inner.onDetachedFromRecyclerView(recyclerView)
		}

		override fun getPreferenceAdapterPosition(key: String): Int {
			return if (inner is PreferenceGroup.PreferencePositionCallback)
				inner.getPreferenceAdapterPosition(key)
			else RecyclerView.NO_POSITION
		}

		override fun getPreferenceAdapterPosition(preference: Preference): Int {
			return if (inner is PreferenceGroup.PreferencePositionCallback)
				inner.getPreferenceAdapterPosition(preference)
			else RecyclerView.NO_POSITION
		}
	}
}
