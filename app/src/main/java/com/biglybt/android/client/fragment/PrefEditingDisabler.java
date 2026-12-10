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
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.*;
import android.view.animation.Animation.AnimationListener;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.biglybt.android.client.OffThread;
import com.biglybt.util.Thunk;

public class PrefEditingDisabler
{
	private static final String TAG = "PrefEditingDisabler";

	private static final boolean TEST_ADD_DELAY = false; //AndroidUtils.DEBUG;

	@Thunk
	ViewGroup topViewGroup;

	@Thunk
	FrameLayout frameLayout;

	@Thunk
	AlphaAnimation setAnim;

	private long disablingStart;

	private final Fragment fragment;

	/** What had focus inside the preferences when the overlay took it */
	private View previousFocus;

	public PrefEditingDisabler(Fragment fragment) {
		this.fragment = fragment;
	}

	@Thunk
	public void enableEditing() {
		if (topViewGroup == null) {
			return;
		}
		if (TEST_ADD_DELAY) {
			try {
				long millis = (long) (Math.random() * 1100);
				Log.e(TAG, "ma=; sleep " + millis);
				Thread.sleep(millis);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		}
		OffThread.runOnUIThread(fragment, false, activity -> {
			if (setAnim != null) {
				Transformation tf = new Transformation();
				setAnim.getTransformation(AnimationUtils.currentAnimationTimeMillis(),
						tf);
				float alpha = tf.getAlpha();
				topViewGroup.clearAnimation();
				setAnim.cancel();
				setAnim = null;

				int duration = (int) Math.min(
						(System.currentTimeMillis() - disablingStart) / 3, 500);
				if (alpha < 1.0f && duration > 10) {
					AlphaAnimation alphaAnimation = new AlphaAnimation(alpha, 1.0f);
					alphaAnimation.setInterpolator(new AccelerateInterpolator());
					alphaAnimation.setDuration(duration);
					alphaAnimation.setFillAfter(true);
					alphaAnimation.setAnimationListener(new AnimationListener() {
						@Override
						public void onAnimationStart(Animation animation) {

						}

						@Override
						public void onAnimationEnd(Animation animation) {
							removeOverlay();
						}

						@Override
						public void onAnimationRepeat(Animation animation) {

						}
					});
					topViewGroup.startAnimation(alphaAnimation);
					return;
				}
			} else {
				topViewGroup.setAlpha(1.0f);
			}
			removeOverlay();
		});
	}

	@Thunk
	void removeOverlay() {
		FrameLayout overlay = frameLayout;
		if (topViewGroup == null || overlay == null) {
			return;
		}
		View restore = previousFocus;
		previousFocus = null;
		if (overlay.hasFocus() && restore != null && restore.isAttachedToWindow()
				&& restore.isShown()) {
			restore.requestFocus();
		}
		topViewGroup.removeView(overlay);
	}

	private static boolean isDescendant(@NonNull ViewGroup ancestor,
			@NonNull View view) {
		ViewParent p = view.getParent();
		while (p != null) {
			if (p == ancestor) {
				return true;
			}
			p = p.getParent();
		}
		return false;
	}

	public void disableEditing(boolean fade) {
		if (setAnim != null) {
			return;
		}
		FragmentActivity activity = fragment.getActivity();

		// Only ever cover this fragment's own list. Before the fragment has a
		// view there is nothing to protect yet; falling back to the activity
		// could find (and keep a reference to) another fragment's list, e.g.
		// the one being replaced in a two-pane layout.
		ViewGroup view = (ViewGroup) fragment.getView();
		topViewGroup = view == null ? null
				: view.findViewById(android.R.id.list_container);

		frameLayout = null;
		if (topViewGroup != null) {
			Context context = fragment.getContext();
			if (context == null) {
				return;
			}
			frameLayout = new FrameLayout(context);
			frameLayout.setClickable(true);
			frameLayout.setFocusable(true);
			topViewGroup.addView(frameLayout);
			frameLayout.bringToFront();
			// Block key input to the preferences only if focus is in them. Taking
			// focus from elsewhere (e.g. a TV navigation pane) would move the
			// user's focus every time the settings refresh.
			View focused = activity == null ? null : activity.getCurrentFocus();
			if (focused != null && isDescendant(topViewGroup, focused)) {
				previousFocus = focused;
				frameLayout.requestFocus();
			} else {
				previousFocus = null;
			}

			if (fade) {
				setAnim = new AlphaAnimation(1.0f, 0.2f);
				setAnim.setInterpolator(new DecelerateInterpolator());
				setAnim.setDuration(1500);
				setAnim.setFillAfter(true);
				setAnim.setFillEnabled(true);
				topViewGroup.startAnimation(setAnim);
			} else {
				topViewGroup.setAlpha(0.2f);
			}
		}

		disablingStart = System.currentTimeMillis();
	}
}
