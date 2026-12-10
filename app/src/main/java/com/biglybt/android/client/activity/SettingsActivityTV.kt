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

package com.biglybt.android.client.activity

import android.content.res.XmlResourceParser
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.FocusFinder
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.biglybt.android.client.AndroidUtils
import com.biglybt.android.client.R
import com.biglybt.android.client.fragment.AllPrefFragmentHandler
import com.biglybt.android.client.fragment.AllSettingsFragmentTV
import com.biglybt.android.client.fragment.PrefFragmentHandlerCreator
import com.biglybt.android.client.fragment.SettingsFragmentTV
import com.biglybt.android.client.rpc.RPCSupports
import org.xmlpull.v1.XmlPullParser

/**
 * Full-screen, two-pane settings for TV: categories on the left, the focused
 * category's settings on the right. Replaces the narrow Leanback side panel,
 * so settings don't need several levels of drill-down on a big screen.
 *
 * The navigation pane lists the top-level categories of the settings XML,
 * their nested screens, and (when the client supports it) the sections of the
 * full core settings, which otherwise sat three levels deep.
 */
open class SettingsActivityTV : SettingsActivity(),
	PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {

	private class NavItem(val type: Int, val title: CharSequence) {
		var indent = false

		var categoryIndex = -1

		var screenKey: String? = null

		var sectionID: String? = null

		fun id(): String {
			return if (sectionID != null) "section:$sectionID"
			else if (screenKey != null) "screen:$screenKey"
			else "category:$categoryIndex"
		}

		fun createFragment(): Fragment {
			val args = Bundle()
			val f: Fragment
			if (sectionID != null) {
				f = AllSettingsFragmentTV()
				args.putString("SectionID", sectionID)
				args.putString("SectionName", title.toString())
			} else {
				f = SettingsFragmentTV()
				if (screenKey != null) {
					args.putString(TARGET_SETTING_PAGE, screenKey)
				} else {
					args.putInt(SettingsFragmentTV.ARG_CATEGORY_INDEX, categoryIndex)
				}
			}
			f.arguments = args
			return f
		}
	}

	private val items = ArrayList<NavItem>()

	private val handler = Handler(Looper.getMainLooper())

	private lateinit var nav: RecyclerView

	private lateinit var detailContainer: ViewGroup

	private lateinit var detailTitle: TextView

	private var selected = -1

	private var restoreSelectedID: String? = null

	private var pendingShow: Runnable? = null

	override fun getThemeId(): Int {
		return 0 // Use AndroidManifest's value
	}

	override fun onCreateWithSession(savedInstanceState: Bundle?) {
		setContentView(R.layout.activity_settings_tv)
		nav = findViewById(R.id.settings_nav)
		detailContainer = findViewById(R.id.settings_detail_container)
		detailTitle = findViewById(R.id.settings_detail_title)

		val session = getSession()
		val subtitle = findViewById<TextView>(R.id.settings_subtitle)
		subtitle.text = session.remoteProfile.nick

		if (savedInstanceState != null) {
			restoreSelectedID = savedInstanceState.getString(STATE_SELECTED)
		}

		val hasAdvanced = buildItems(
			PrefFragmentHandlerCreator.getPrefID(this))

		nav.layoutManager = LinearLayoutManager(this)
		nav.adapter = NavAdapter()
		nav.itemAnimator = null // keeps focus on rebinds

		supportFragmentManager.addOnBackStackChangedListener {
			updateDetailTitle()
		}

		onBackPressedDispatcher.addCallback(this,
			object : OnBackPressedCallback(true) {
				override fun handleOnBackPressed() {
					onBack()
				}
			})

		var initial = indexOf(restoreSelectedID)
		if (initial < 0) {
			initial = nextItem(0)
		}
		if (initial >= 0) {
			show(initial)
			val finalInitial = initial
			nav.post { focusNavItem(finalInitial) }
		}

		if (hasAdvanced && session.getSupports(RPCSupports.SUPPORTS_CONFIG)) {
			AllPrefFragmentHandler.loadSubSections(session, "root") { subSections ->
				handler.post { addSections(subSections) }
			}
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		if (selected >= 0 && selected < items.size) {
			outState.putString(STATE_SELECTED, items[selected].id())
		}
	}

	override fun onDestroy() {
		handler.removeCallbacksAndMessages(null)
		super.onDestroy()
	}

	/**
	 * @return whether the XML has the "advanced" category, which on TV is
	 * replaced by the core settings sections
	 */
	private fun buildItems(prefXmlID: Int): Boolean {
		var hasAdvanced = false
		try {
			resources.getXml(prefXmlID).use { parser ->
				var depth = 0
				var topIndex = -1
				while (true) {
					val event = parser.next()
					if (event == XmlPullParser.END_DOCUMENT) {
						break
					}
					if (event == XmlPullParser.END_TAG) {
						depth--
						continue
					}
					if (event != XmlPullParser.START_TAG) {
						continue
					}
					depth++
					val tag = parser.name
					if (depth == 2) {
						topIndex++
						val key = parser.getAttributeValue(ANDROID_NS, "key")
						if (KEY_ADVANCED == key) {
							hasAdvanced = true
							continue
						}
						if (tag.endsWith("PreferenceCategory")) {
							val item = NavItem(TYPE_ITEM, getTitle(parser))
							item.categoryIndex = topIndex
							items.add(item)
						} else if (tag.endsWith("PreferenceScreen")) {
							val item = NavItem(TYPE_ITEM, getTitle(parser))
							item.screenKey = key
							items.add(item)
						}
					} else if (depth == 3 && tag.endsWith("PreferenceScreen")) {
						val item = NavItem(TYPE_ITEM, getTitle(parser))
						item.screenKey = parser.getAttributeValue(ANDROID_NS, "key")
						item.indent = true
						items.add(item)
					}
				}
			}
		} catch (e: Exception) {
			Log.e(TAG, "buildItems", e)
		}
		return hasAdvanced
	}

	private fun getTitle(parser: XmlResourceParser): CharSequence {
		val resID = parser.getAttributeResourceValue(ANDROID_NS, "title", 0)
		if (resID != 0) {
			return getText(resID)
		}
		val title: String? = parser.getAttributeValue(ANDROID_NS, "title")
		return title ?: ""
	}

	private fun addSections(subSections: List<Array<String>>) {
		if (isFinishing || subSections.isEmpty()) {
			return
		}
		val selectedID = if (selected >= 0) items[selected].id() else null
		val start = items.size
		items.add(NavItem(TYPE_HEADER, getText(R.string.prefcat_advanced)))
		for (idName in subSections) {
			val item = NavItem(TYPE_ITEM, AndroidUtils.fromHTML(idName[1]))
			item.sectionID = idName[0]
			items.add(item)
		}
		val adapter: RecyclerView.Adapter<*>? = nav.adapter
		if (adapter != null) {
			adapter.notifyItemRangeInserted(start, items.size - start)
		}
		// Restore a section that was selected before a recreate
		val restore = indexOf(restoreSelectedID)
		if (restore >= start && items[restore].id() != selectedID) {
			show(restore)
			focusNavItem(restore)
		}
		restoreSelectedID = null
	}

	private fun indexOf(id: String?): Int {
		if (id == null) {
			return -1
		}
		for (i in items.indices) {
			if (items[i].id() == id) {
				return i
			}
		}
		return -1
	}

	private fun nextItem(from: Int): Int {
		for (i in from until items.size) {
			if (items[i].type == TYPE_ITEM) {
				return i
			}
		}
		return -1
	}

	private fun show(position: Int) {
		if (position < 0 || position >= items.size) {
			return
		}
		cancelPendingShow()
		val fm = supportFragmentManager
		if (position == selected
			&& fm.findFragmentById(R.id.settings_detail_container) != null) {
			return
		}
		selected = position
		updateActivated()

		val item = items[position]
		if (fm.isStateSaved) {
			return
		}
		fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
		fm.beginTransaction().replace(R.id.settings_detail_container,
			item.createFragment()).commitNow()
		updateDetailTitle()
	}

	private fun cancelPendingShow() {
		val pending = pendingShow
		if (pending != null) {
			handler.removeCallbacks(pending)
			pendingShow = null
		}
	}

	private fun updateActivated() {
		for (i in 0 until nav.childCount) {
			val child = nav.getChildAt(i)
			val pos = nav.getChildAdapterPosition(child)
			child.isActivated = pos == selected
		}
	}

	private fun updateDetailTitle() {
		if (selected < 0 || selected >= items.size) {
			return
		}
		var title: CharSequence = items[selected].title
		val f = supportFragmentManager.findFragmentById(
			R.id.settings_detail_container)
		val args = f?.arguments
		if (f is AllSettingsFragmentTV && args != null) {
			// Sub-section: show its path, e.g. "Connection > Proxy"
			val name = args.getString("SectionName")
			val parent = args.getString("ParentSectionName")
			if (name != null) {
				title = AndroidUtils.fromHTML(
					if (parent == null) name else "$parent > $name")
			}
		}
		detailTitle.text = title
	}

	private fun focusNavItem(position: Int) {
		val vh = nav.findViewHolderForAdapterPosition(position)
		if (vh != null) {
			vh.itemView.requestFocus()
		} else {
			nav.scrollToPosition(position)
			nav.post {
				val vh2 = nav.findViewHolderForAdapterPosition(position)
				if (vh2 != null) {
					vh2.itemView.requestFocus()
				}
			}
		}
	}

	private fun focusDetail(triesLeft: Int) {
		val first: View? = FocusFinder.getInstance().findNextFocus(detailContainer,
			null, View.FOCUS_RIGHT)
		if (first != null && first !== detailContainer) {
			first.requestFocus()
			detailContainer.isFocusable = false
		} else if (triesLeft > 0) {
			handler.postDelayed({ focusDetail(triesLeft - 1) }, 50)
		}
	}

	private fun detailHasFocus(): Boolean {
		val focus: View? = currentFocus
		return (focus != null
			&& (focus === detailContainer || isInside(focus, detailContainer)))
	}

	/**
	 * Sub-sections of the full settings open in the detail pane, on its back
	 * stack.
	 */
	override fun onPreferenceStartFragment(caller: PreferenceFragmentCompat,
		pref: Preference): Boolean {
		val className: String? = pref.fragment
		val fm = supportFragmentManager
		if (className == null || fm.isStateSaved) {
			return false
		}
		val f = fm.fragmentFactory.instantiate(classLoader, className)
		f.arguments = pref.extras
		parkFocusInDetail()
		fm.beginTransaction().replace(R.id.settings_detail_container, f).addToBackStack(
			null).commit()
		fm.executePendingTransactions()
		unparkAndFocusDetail()
		return true
	}

	/**
	 * Keep focus on the detail pane while its fragment is swapped. Otherwise
	 * removing the focused row hands focus to the navigation pane, which would
	 * then show the category it lands on.
	 */
	private fun parkFocusInDetail() {
		detailContainer.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
		detailContainer.isFocusable = true
		detailContainer.requestFocus()
	}

	private fun unparkAndFocusDetail() {
		detailContainer.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
		// Stay focusable until a row takes focus, then give it up
		focusDetail(10)
	}

	private fun onBack() {
		if (detailHasFocus()) {
			val fm = supportFragmentManager
			if (fm.backStackEntryCount > 0) {
				parkFocusInDetail()
				fm.popBackStackImmediate()
				unparkAndFocusDetail()
			} else {
				focusNavItem(selected)
			}
			return
		}
		finish()
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		// Leaving the detail pane to the left returns to the selected category,
		// not whichever item happens to be level with the focused setting.
		if (event.action == KeyEvent.ACTION_DOWN
			&& event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
			&& detailHasFocus()) {
			val focus: View? = currentFocus
			val next: View? = FocusFinder.getInstance().findNextFocus(detailContainer,
				focus, View.FOCUS_LEFT)
			if (next == null) {
				focusNavItem(selected)
				return true
			}
		}
		// Up/down at the end of the detail pane stays there, instead of jumping
		// to whichever category happens to be beside it.
		if (event.action == KeyEvent.ACTION_DOWN
			&& (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
				|| event.keyCode == KeyEvent.KEYCODE_DPAD_UP)
			&& detailHasFocus()) {
			val focus: View? = currentFocus
			val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
				View.FOCUS_DOWN else View.FOCUS_UP
			val next: View? = focus?.focusSearch(direction)
			if (next != null && next !== focus && isInside(next, detailContainer)) {
				next.requestFocus(direction)
			}
			return true
		}
		// Same for the ends of the navigation list: stay on the first/last
		// category instead of jumping into the detail pane.
		if (event.action == KeyEvent.ACTION_DOWN
			&& (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
				|| event.keyCode == KeyEvent.KEYCODE_DPAD_UP)) {
			val focus: View? = currentFocus
			if (focus != null && isInside(focus, nav)) {
				val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
					View.FOCUS_DOWN else View.FOCUS_UP
				val next: View? = focus.focusSearch(direction)
				if (next == null || !isInside(next, nav)) {
					return true
				}
			}
		}
		return super.dispatchKeyEvent(event)
	}

	private inner class NavAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
		override fun getItemViewType(position: Int): Int {
			return items[position].type
		}

		override fun onCreateViewHolder(parent: ViewGroup,
			viewType: Int): RecyclerView.ViewHolder {
			val view = LayoutInflater.from(parent.context).inflate(
				if (viewType == TYPE_HEADER) R.layout.row_tv_settings_nav_header
				else R.layout.row_tv_settings_nav,
				parent, false)
			val vh = object : RecyclerView.ViewHolder(view) {
			}
			if (viewType == TYPE_ITEM) {
				view.setOnFocusChangeListener { _, hasFocus ->
					cancelPendingShow()
					if (!hasFocus) {
						return@setOnFocusChangeListener
					}
					val pos = vh.bindingAdapterPosition
					if (pos == RecyclerView.NO_POSITION || pos == selected) {
						return@setOnFocusChangeListener
					}
					val pending = Runnable {
						pendingShow = null
						show(pos)
					}
					pendingShow = pending
					handler.postDelayed(pending, SHOW_DELAY_MS)
				}
				view.setOnClickListener {
					val pos = vh.bindingAdapterPosition
					if (pos == RecyclerView.NO_POSITION) {
						return@setOnClickListener
					}
					show(pos)
					focusDetail(5)
				}
			}
			return vh
		}

		override fun onBindViewHolder(holder: RecyclerView.ViewHolder,
			position: Int) {
			val item = items[position]
			val tv = holder.itemView as TextView
			tv.text = item.title
			if (item.type == TYPE_ITEM) {
				val padStart = tv.resources.getDimensionPixelSize(
					if (item.indent) R.dimen.tv_settings_nav_indent
					else R.dimen.tv_settings_nav_padding)
				tv.setPaddingRelative(padStart, tv.paddingTop,
					tv.paddingEnd, tv.paddingBottom)
				tv.isActivated = position == selected
			}
		}

		override fun getItemCount(): Int {
			return items.size
		}
	}

	companion object {
		private const val TAG = "SettingsTV"

		private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

		private const val KEY_ADVANCED = "advanced"

		private const val STATE_SELECTED = "selectedKey"

		/** Wait before following focus, so scrolling the list stays smooth */
		private const val SHOW_DELAY_MS = 250L

		private const val TYPE_HEADER = 0

		private const val TYPE_ITEM = 1

		private fun isInside(view: View, ancestor: View): Boolean {
			var p = view.parent
			while (p != null) {
				if (p === ancestor) {
					return true
				}
				p = p.parent
			}
			return false
		}
	}
}
