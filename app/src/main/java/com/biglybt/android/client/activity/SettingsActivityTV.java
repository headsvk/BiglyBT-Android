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

package com.biglybt.android.client.activity;

import android.content.res.XmlResourceParser;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.biglybt.android.client.AndroidUtils;
import com.biglybt.android.client.R;
import com.biglybt.android.client.fragment.AllPrefFragmentHandler;
import com.biglybt.android.client.fragment.AllSettingsFragmentTV;
import com.biglybt.android.client.fragment.PrefFragmentHandlerCreator;
import com.biglybt.android.client.fragment.SettingsFragmentTV;
import com.biglybt.android.client.rpc.RPCSupports;
import com.biglybt.android.client.session.Session;
import com.biglybt.util.Thunk;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen, two-pane settings for TV: categories on the left, the focused
 * category's settings on the right. Replaces the narrow Leanback side panel,
 * so settings don't need several levels of drill-down on a big screen.
 * <p/>
 * The navigation pane lists the top-level categories of the settings XML,
 * their nested screens, and (when the client supports it) the sections of the
 * full core settings, which otherwise sat three levels deep.
 */
public class SettingsActivityTV
	extends SettingsActivity
	implements PreferenceFragmentCompat.OnPreferenceStartFragmentCallback
{
	private static final String TAG = "SettingsTV";

	private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

	private static final String KEY_ADVANCED = "advanced";

	private static final String STATE_SELECTED = "selectedKey";

	/** Wait before following focus, so scrolling the list stays smooth */
	private static final long SHOW_DELAY_MS = 250;

	static final int TYPE_HEADER = 0;

	static final int TYPE_ITEM = 1;

	static final class NavItem
	{
		final int type;

		@NonNull
		final CharSequence title;

		boolean indent;

		int categoryIndex = -1;

		String screenKey;

		String sectionID;

		NavItem(int type, @NonNull CharSequence title) {
			this.type = type;
			this.title = title;
		}

		@NonNull
		String id() {
			return sectionID != null ? "section:" + sectionID
					: screenKey != null ? "screen:" + screenKey
							: "category:" + categoryIndex;
		}

		@NonNull
		Fragment createFragment() {
			Bundle args = new Bundle();
			Fragment f;
			if (sectionID != null) {
				f = new AllSettingsFragmentTV();
				args.putString("SectionID", sectionID);
				args.putString("SectionName", title.toString());
			} else {
				f = new SettingsFragmentTV();
				if (screenKey != null) {
					args.putString(TARGET_SETTING_PAGE, screenKey);
				} else {
					args.putInt(SettingsFragmentTV.ARG_CATEGORY_INDEX, categoryIndex);
				}
			}
			f.setArguments(args);
			return f;
		}
	}

	@Thunk
	final List<NavItem> items = new ArrayList<>();

	@Thunk
	final Handler handler = new Handler(Looper.getMainLooper());

	@Thunk
	RecyclerView nav;

	private ViewGroup detailContainer;

	private TextView detailTitle;

	@Thunk
	int selected = -1;

	private String restoreSelectedID;

	@Thunk
	Runnable pendingShow;

	@Override
	public int getThemeId() {
		return 0; // Use AndroidManifest's value
	}

	@Override
	protected void onCreateWithSession(@Nullable Bundle savedInstanceState) {
		setContentView(R.layout.activity_settings_tv);
		nav = findViewById(R.id.settings_nav);
		detailContainer = findViewById(R.id.settings_detail_container);
		detailTitle = findViewById(R.id.settings_detail_title);

		Session session = getSession();
		TextView subtitle = findViewById(R.id.settings_subtitle);
		subtitle.setText(session.getRemoteProfile().getNick());

		if (savedInstanceState != null) {
			restoreSelectedID = savedInstanceState.getString(STATE_SELECTED);
		}

		boolean hasAdvanced = buildItems(
				PrefFragmentHandlerCreator.getPrefID(this));

		nav.setLayoutManager(new LinearLayoutManager(this));
		nav.setAdapter(new NavAdapter());
		nav.setItemAnimator(null); // keeps focus on rebinds

		getSupportFragmentManager().addOnBackStackChangedListener(
				this::updateDetailTitle);

		getOnBackPressedDispatcher().addCallback(this,
				new OnBackPressedCallback(true) {
					@Override
					public void handleOnBackPressed() {
						onBack();
					}
				});

		int initial = indexOf(restoreSelectedID);
		if (initial < 0) {
			initial = nextItem(0);
		}
		if (initial >= 0) {
			show(initial);
			int finalInitial = initial;
			nav.post(() -> focusNavItem(finalInitial));
		}

		if (hasAdvanced && session.getSupports(RPCSupports.SUPPORTS_CONFIG)) {
			AllPrefFragmentHandler.loadSubSections(session, "root",
					subSections -> handler.post(() -> addSections(subSections)));
		}
	}

	@Override
	protected void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		if (selected >= 0 && selected < items.size()) {
			outState.putString(STATE_SELECTED, items.get(selected).id());
		}
	}

	@Override
	protected void onDestroy() {
		handler.removeCallbacksAndMessages(null);
		super.onDestroy();
	}

	/**
	 * @return whether the XML has the "advanced" category, which on TV is
	 * replaced by the core settings sections
	 */
	private boolean buildItems(int prefXmlID) {
		boolean hasAdvanced = false;
		try (XmlResourceParser parser = getResources().getXml(prefXmlID)) {
			int depth = 0;
			int topIndex = -1;
			int event;
			while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
				if (event == XmlPullParser.END_TAG) {
					depth--;
					continue;
				}
				if (event != XmlPullParser.START_TAG) {
					continue;
				}
				depth++;
				String tag = parser.getName();
				if (depth == 2) {
					topIndex++;
					String key = parser.getAttributeValue(ANDROID_NS, "key");
					if (KEY_ADVANCED.equals(key)) {
						hasAdvanced = true;
						continue;
					}
					if (tag.endsWith("PreferenceCategory")) {
						NavItem item = new NavItem(TYPE_ITEM, getTitle(parser));
						item.categoryIndex = topIndex;
						items.add(item);
					} else if (tag.endsWith("PreferenceScreen")) {
						NavItem item = new NavItem(TYPE_ITEM, getTitle(parser));
						item.screenKey = key;
						items.add(item);
					}
				} else if (depth == 3 && tag.endsWith("PreferenceScreen")) {
					NavItem item = new NavItem(TYPE_ITEM, getTitle(parser));
					item.screenKey = parser.getAttributeValue(ANDROID_NS, "key");
					item.indent = true;
					items.add(item);
				}
			}
		} catch (Exception e) {
			Log.e(TAG, "buildItems", e);
		}
		return hasAdvanced;
	}

	@NonNull
	private CharSequence getTitle(@NonNull XmlResourceParser parser) {
		int resID = parser.getAttributeResourceValue(ANDROID_NS, "title", 0);
		if (resID != 0) {
			return getText(resID);
		}
		String title = parser.getAttributeValue(ANDROID_NS, "title");
		return title == null ? "" : title;
	}

	@Thunk
	void addSections(@NonNull List<String[]> subSections) {
		if (isFinishing() || subSections.isEmpty()) {
			return;
		}
		String selectedID = selected >= 0 ? items.get(selected).id() : null;
		int start = items.size();
		items.add(new NavItem(TYPE_HEADER, getText(R.string.prefcat_advanced)));
		for (String[] idName : subSections) {
			NavItem item = new NavItem(TYPE_ITEM, AndroidUtils.fromHTML(idName[1]));
			item.sectionID = idName[0];
			items.add(item);
		}
		RecyclerView.Adapter<?> adapter = nav.getAdapter();
		if (adapter != null) {
			adapter.notifyItemRangeInserted(start, items.size() - start);
		}
		// Restore a section that was selected before a recreate
		int restore = indexOf(restoreSelectedID);
		if (restore >= start && !items.get(restore).id().equals(selectedID)) {
			show(restore);
			focusNavItem(restore);
		}
		restoreSelectedID = null;
	}

	private int indexOf(@Nullable String id) {
		if (id == null) {
			return -1;
		}
		for (int i = 0; i < items.size(); i++) {
			if (items.get(i).id().equals(id)) {
				return i;
			}
		}
		return -1;
	}

	private int nextItem(int from) {
		for (int i = from; i < items.size(); i++) {
			if (items.get(i).type == TYPE_ITEM) {
				return i;
			}
		}
		return -1;
	}

	@Thunk
	void show(int position) {
		if (position < 0 || position >= items.size()) {
			return;
		}
		cancelPendingShow();
		FragmentManager fm = getSupportFragmentManager();
		if (position == selected
				&& fm.findFragmentById(R.id.settings_detail_container) != null) {
			return;
		}
		selected = position;
		updateActivated();

		NavItem item = items.get(position);
		if (fm.isStateSaved()) {
			return;
		}
		fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
		fm.beginTransaction().replace(R.id.settings_detail_container,
				item.createFragment()).commitNow();
		updateDetailTitle();
	}

	@Thunk
	void cancelPendingShow() {
		if (pendingShow != null) {
			handler.removeCallbacks(pendingShow);
			pendingShow = null;
		}
	}

	private void updateActivated() {
		for (int i = 0, n = nav.getChildCount(); i < n; i++) {
			View child = nav.getChildAt(i);
			int pos = nav.getChildAdapterPosition(child);
			child.setActivated(pos == selected);
		}
	}

	@Thunk
	void updateDetailTitle() {
		if (selected < 0 || selected >= items.size()) {
			return;
		}
		CharSequence title = items.get(selected).title;
		Fragment f = getSupportFragmentManager().findFragmentById(
				R.id.settings_detail_container);
		Bundle args = f == null ? null : f.getArguments();
		if (f instanceof AllSettingsFragmentTV && args != null) {
			// Sub-section: show its path, e.g. "Connection > Proxy"
			String name = args.getString("SectionName");
			String parent = args.getString("ParentSectionName");
			if (name != null) {
				title = AndroidUtils.fromHTML(
						parent == null ? name : parent + " > " + name);
			}
		}
		detailTitle.setText(title);
	}

	@Thunk
	void focusNavItem(int position) {
		RecyclerView.ViewHolder vh = nav.findViewHolderForAdapterPosition(
				position);
		if (vh != null) {
			vh.itemView.requestFocus();
		} else {
			nav.scrollToPosition(position);
			nav.post(() -> {
				RecyclerView.ViewHolder vh2 = nav.findViewHolderForAdapterPosition(
						position);
				if (vh2 != null) {
					vh2.itemView.requestFocus();
				}
			});
		}
	}

	@Thunk
	void focusDetail(int triesLeft) {
		View first = FocusFinder.getInstance().findNextFocus(detailContainer, null,
				View.FOCUS_RIGHT);
		if (first != null && first != detailContainer) {
			first.requestFocus();
			detailContainer.setFocusable(false);
		} else if (triesLeft > 0) {
			handler.postDelayed(() -> focusDetail(triesLeft - 1), 50);
		}
	}

	private boolean detailHasFocus() {
		View focus = getCurrentFocus();
		return focus != null
				&& (focus == detailContainer || isInside(focus, detailContainer));
	}

	private static boolean isInside(@NonNull View view, @NonNull View ancestor) {
		ViewParent p = view.getParent();
		while (p != null) {
			if (p == ancestor) {
				return true;
			}
			p = p.getParent();
		}
		return false;
	}

	/**
	 * Sub-sections of the full settings open in the detail pane, on its back
	 * stack.
	 */
	@Override
	public boolean onPreferenceStartFragment(
			@NonNull PreferenceFragmentCompat caller, @NonNull Preference pref) {
		String className = pref.getFragment();
		FragmentManager fm = getSupportFragmentManager();
		if (className == null || fm.isStateSaved()) {
			return false;
		}
		Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(),
				className);
		f.setArguments(pref.getExtras());
		parkFocusInDetail();
		fm.beginTransaction().replace(R.id.settings_detail_container, f).addToBackStack(
				null).commit();
		fm.executePendingTransactions();
		unparkAndFocusDetail();
		return true;
	}

	/**
	 * Keep focus on the detail pane while its fragment is swapped. Otherwise
	 * removing the focused row hands focus to the navigation pane, which would
	 * then show the category it lands on.
	 */
	private void parkFocusInDetail() {
		detailContainer.setDescendantFocusability(
				ViewGroup.FOCUS_BLOCK_DESCENDANTS);
		detailContainer.setFocusable(true);
		detailContainer.requestFocus();
	}

	private void unparkAndFocusDetail() {
		detailContainer.setDescendantFocusability(
				ViewGroup.FOCUS_AFTER_DESCENDANTS);
		// Stay focusable until a row takes focus, then give it up
		focusDetail(10);
	}

	@Thunk
	void onBack() {
		if (detailHasFocus()) {
			FragmentManager fm = getSupportFragmentManager();
			if (fm.getBackStackEntryCount() > 0) {
				parkFocusInDetail();
				fm.popBackStackImmediate();
				unparkAndFocusDetail();
			} else {
				focusNavItem(selected);
			}
			return;
		}
		finish();
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent event) {
		// Leaving the detail pane to the left returns to the selected category,
		// not whichever item happens to be level with the focused setting.
		if (event.getAction() == KeyEvent.ACTION_DOWN
				&& event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
				&& detailHasFocus()) {
			View focus = getCurrentFocus();
			View next = FocusFinder.getInstance().findNextFocus(detailContainer,
					focus, View.FOCUS_LEFT);
			if (next == null) {
				focusNavItem(selected);
				return true;
			}
		}
		// Up/down at the end of the detail pane stays there, instead of jumping
		// to whichever category happens to be beside it.
		if (event.getAction() == KeyEvent.ACTION_DOWN
				&& (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
						|| event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP)
				&& detailHasFocus()) {
			View focus = getCurrentFocus();
			int direction = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
					? View.FOCUS_DOWN : View.FOCUS_UP;
			View next = focus == null ? null : focus.focusSearch(direction);
			if (next != null && next != focus && isInside(next, detailContainer)) {
				next.requestFocus(direction);
			}
			return true;
		}
		// Same for the ends of the navigation list: stay on the first/last
		// category instead of jumping into the detail pane.
		if (event.getAction() == KeyEvent.ACTION_DOWN
				&& (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
						|| event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP)) {
			View focus = getCurrentFocus();
			if (focus != null && isInside(focus, nav)) {
				int direction = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
						? View.FOCUS_DOWN : View.FOCUS_UP;
				View next = focus.focusSearch(direction);
				if (next == null || !isInside(next, nav)) {
					return true;
				}
			}
		}
		return super.dispatchKeyEvent(event);
	}

	private final class NavAdapter
		extends RecyclerView.Adapter<RecyclerView.ViewHolder>
	{
		@Override
		public int getItemViewType(int position) {
			return items.get(position).type;
		}

		@NonNull
		@Override
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent,
				int viewType) {
			View view = LayoutInflater.from(parent.getContext()).inflate(
					viewType == TYPE_HEADER ? R.layout.row_tv_settings_nav_header
							: R.layout.row_tv_settings_nav,
					parent, false);
			RecyclerView.ViewHolder vh = new RecyclerView.ViewHolder(view) {
			};
			if (viewType == TYPE_ITEM) {
				view.setOnFocusChangeListener((v, hasFocus) -> {
					cancelPendingShow();
					if (!hasFocus) {
						return;
					}
					int pos = vh.getBindingAdapterPosition();
					if (pos == RecyclerView.NO_POSITION || pos == selected) {
						return;
					}
					pendingShow = () -> {
						pendingShow = null;
						show(pos);
					};
					handler.postDelayed(pendingShow, SHOW_DELAY_MS);
				});
				view.setOnClickListener(v -> {
					int pos = vh.getBindingAdapterPosition();
					if (pos == RecyclerView.NO_POSITION) {
						return;
					}
					show(pos);
					focusDetail(5);
				});
			}
			return vh;
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
				int position) {
			NavItem item = items.get(position);
			TextView tv = (TextView) holder.itemView;
			tv.setText(item.title);
			if (item.type == TYPE_ITEM) {
				int padStart = tv.getResources().getDimensionPixelSize(
						item.indent ? R.dimen.tv_settings_nav_indent
								: R.dimen.tv_settings_nav_padding);
				tv.setPaddingRelative(padStart, tv.getPaddingTop(),
						tv.getPaddingEnd(), tv.getPaddingBottom());
				tv.setActivated(position == selected);
			}
		}

		@Override
		public int getItemCount() {
			return items.size();
		}
	}
}
