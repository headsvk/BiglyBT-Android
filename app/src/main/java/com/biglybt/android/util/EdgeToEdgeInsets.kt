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


package com.biglybt.android.util

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Edge-to-edge is enforced for apps targeting API 35+. The app's layouts were
 * written for the old model (the system reserved space for the bars), and only
 * some of them handle insets, so handle them once for every activity:
 * pad the activity's content view by the system bar, display cutout and IME
 * insets, paint the status bar strip like the old colored status bar, and
 * consume the insets so no child view pads twice.
 */
object EdgeToEdgeInsets {
	@JvmStatic
	fun apply(contentView: View, @ColorInt statusBarColor: Int) {
		val background = StatusBarBackground(statusBarColor,
			contentView.background)
		contentView.background = background
		ViewCompat.setOnApplyWindowInsetsListener(contentView) { v, windowInsets ->
			val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
				or WindowInsetsCompat.Type.displayCutout())
			val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
			v.setPadding(bars.left, bars.top, bars.right,
				maxOf(bars.bottom, ime.bottom))
			background.setTopInset(bars.top)
			WindowInsetsCompat.CONSUMED
		}
		ViewCompat.requestApplyInsets(contentView)
	}

	/** Draws the original background, plus a solid strip behind the status bar. */
	private class StatusBarBackground(@ColorInt color: Int,
		private val original: Drawable?) : Drawable() {
		private val paint = Paint()

		private var topInset = 0

		init {
			paint.color = color
		}

		fun setTopInset(topInset: Int) {
			if (this.topInset != topInset) {
				this.topInset = topInset
				invalidateSelf()
			}
		}

		override fun onBoundsChange(bounds: Rect) {
			original?.bounds = bounds
		}

		override fun draw(canvas: Canvas) {
			original?.draw(canvas)
			if (topInset > 0) {
				val b = bounds
				canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(),
					(b.top + topInset).toFloat(), paint)
			}
		}

		override fun setAlpha(alpha: Int) {
			paint.alpha = alpha
		}

		override fun setColorFilter(colorFilter: ColorFilter?) {
			paint.colorFilter = colorFilter
		}

		@Deprecated("Deprecated in Java")
		override fun getOpacity(): Int {
			return PixelFormat.TRANSLUCENT
		}
	}
}
