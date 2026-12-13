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

package com.biglybt.android.client.dialog

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.biglybt.android.client.OffThread
import com.biglybt.android.client.R
import com.biglybt.android.client.session.SessionManager
import com.biglybt.android.util.BiglyCoreUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * "Waiting for VPN": the local core's start is held because the VPN kill
 * switch is on and its network (e.g. tun0) is down
 * ([BiglyCoreUtils.getHeldForBindNetwork], reported by the core service).
 * Shown instead of "Error Connecting" (whose only button, Log Out, is wrong
 * here). Goes away by itself once the core starts; the session then connects.
 */
class DialogFragmentWaitingForBindNetwork : DialogFragmentBase() {

	override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
		val activity = requireActivity()
		isCancelable = false
		val builder = MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.waiting_for_vpn_title)
			.setMessage(message(activity))
			// Buttons are wired in onStart, so they don't close the dialog
			.setNegativeButton(R.string.waiting_for_vpn_turn_off, null)
			.setNeutralButton(R.string.waiting_for_vpn_shut_down, null)
		if (vpnSettingsIntent().resolveActivity(activity.packageManager) != null) {
			builder.setPositiveButton(R.string.waiting_for_vpn_settings, null)
		}
		return builder.create()
	}

	override fun onStart() {
		super.onStart()
		// The list's "loading" logo pulses until the first list arrives, which
		// can be hours away: 60 fps redraws behind this dialog for nothing
		activity?.findViewById<View>(R.id.wait_logo)?.clearAnimation()
		val dialog = dialog as? AlertDialog ?: return
		dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
			try {
				startActivity(vpnSettingsIntent())
			} catch (e: ActivityNotFoundException) {
				Log.w(TAG, "VPN settings", e)
			}
		}
		dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener {
			// The core starts without the kill switch; update() closes this
			BiglyCoreUtils.turnOffKillSwitch()
		}
		dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
			BiglyCoreUtils.stopHeldCoreService()
			dismissAllowingStateLoss()
			SessionManager.findCoreSession()?.let {
				SessionManager.removeSession(it.remoteProfile.getID(), true)
			}
		}
	}

	/** Shows the current state's text */
	internal fun refresh() {
		val activity = activity ?: return
		(dialog as? AlertDialog)?.setMessage(message(activity))
	}

	companion object {
		const val TAG = "WaitingForBindNetwork"

		private fun vpnSettingsIntent() = Intent(Settings.ACTION_VPN_SETTINGS)

		private fun message(activity: FragmentActivity): String {
			val bindIP = BiglyCoreUtils.getHeldForBindNetwork() ?: ""
			return activity.getString(if (BiglyCoreUtils.isHeldNotRouted())
				R.string.waiting_for_vpn_not_routed else R.string.waiting_for_vpn_text,
				bindIP)
		}

		/**
		 * Shows, refreshes or closes the dialog in the core session's activity,
		 * following [BiglyCoreUtils.getHeldForBindNetwork]
		 */
		@JvmStatic
		fun update() {
			val activity = SessionManager.findCoreSession()?.currentActivity
			if (activity != null) {
				update(activity)
			}
		}

		/** As [update], in [activity] (e.g. the one opening the core session) */
		@JvmStatic
		fun update(activity: FragmentActivity?) {
			if (activity == null) {
				return
			}
			OffThread.runOnUIThread {
				if (activity.isFinishing) {
					return@runOnUIThread
				}
				val fm = activity.supportFragmentManager
				if (fm.isDestroyed) {
					return@runOnUIThread
				}
				val shown = fm.fragments.filterIsInstance<DialogFragmentWaitingForBindNetwork>()
				if (BiglyCoreUtils.getHeldForBindNetwork() == null) {
					shown.forEach { it.dismissAllowingStateLoss() }
				} else if (shown.isNotEmpty()) {
					shown.forEach { it.refresh() }
				} else if (!fm.isStateSaved) {
					// Now, not show(): Session.open and the service's message both
					// get here, and an uncommitted show() isn't found by the other
					DialogFragmentWaitingForBindNetwork().showNow(fm, TAG)
				}
			}
		}

		/** Whether the dialog is showing in [activity] */
		@JvmStatic
		fun isShowing(activity: FragmentActivity): Boolean =
			activity.supportFragmentManager.fragments
				.any { it is DialogFragmentWaitingForBindNetwork }
	}
}
