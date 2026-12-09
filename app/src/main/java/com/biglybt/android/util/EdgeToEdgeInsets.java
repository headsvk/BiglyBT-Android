/*
 * Copyright (c) Azureus Software, Inc, All Rights Reserved.
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place - Suite 330, Boston, MA  02111-1307, USA.
 */


package com.biglybt.android.util;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Edge-to-edge is enforced for apps targeting API 35+. The app's layouts were
 * written for the old model (the system reserved space for the bars), and only
 * some of them handle insets, so handle them once for every activity:
 * pad the activity's content view by the system bar, display cutout and IME
 * insets, paint the status bar strip like the old colored status bar, and
 * consume the insets so no child view pads twice.
 */
public final class EdgeToEdgeInsets
{
	private EdgeToEdgeInsets() {
	}

	public static void apply(@NonNull View contentView,
			@ColorInt int statusBarColor) {
		StatusBarBackground background = new StatusBarBackground(statusBarColor,
				contentView.getBackground());
		contentView.setBackground(background);
		ViewCompat.setOnApplyWindowInsetsListener(contentView, (v, windowInsets) -> {
			Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
					| WindowInsetsCompat.Type.displayCutout());
			Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
			v.setPadding(bars.left, bars.top, bars.right,
					Math.max(bars.bottom, ime.bottom));
			background.setTopInset(bars.top);
			return WindowInsetsCompat.CONSUMED;
		});
		ViewCompat.requestApplyInsets(contentView);
	}

	/** Draws the original background, plus a solid strip behind the status bar. */
	private static final class StatusBarBackground
		extends Drawable
	{
		private final Paint paint = new Paint();

		@Nullable
		private final Drawable original;

		private int topInset;

		StatusBarBackground(@ColorInt int color, @Nullable Drawable original) {
			paint.setColor(color);
			this.original = original;
		}

		void setTopInset(int topInset) {
			if (this.topInset != topInset) {
				this.topInset = topInset;
				invalidateSelf();
			}
		}

		@Override
		protected void onBoundsChange(@NonNull android.graphics.Rect bounds) {
			if (original != null) {
				original.setBounds(bounds);
			}
		}

		@Override
		public void draw(@NonNull Canvas canvas) {
			if (original != null) {
				original.draw(canvas);
			}
			if (topInset > 0) {
				android.graphics.Rect b = getBounds();
				canvas.drawRect(b.left, b.top, b.right, b.top + topInset, paint);
			}
		}

		@Override
		public void setAlpha(int alpha) {
			paint.setAlpha(alpha);
		}

		@Override
		public void setColorFilter(@Nullable ColorFilter colorFilter) {
			paint.setColorFilter(colorFilter);
		}

		@Override
		public int getOpacity() {
			return PixelFormat.TRANSLUCENT;
		}
	}
}
