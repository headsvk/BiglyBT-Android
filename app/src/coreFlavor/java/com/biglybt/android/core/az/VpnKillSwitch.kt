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

package com.biglybt.android.core.az

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.biglybt.android.util.BindNetworks
import com.biglybt.core.config.COConfigurationManager
import com.biglybt.core.config.ConfigKeys.Connection

/**
 * The simple "VPN kill switch" setting, in the core's process.
 *
 * Turned on, it sets the kill switch the user would otherwise set by hand in
 * Full Settings: "Enforce Bind IP" and "Check Bind IP On Start" on, and
 * "Bind IP" to the VPN's interface. It then keeps "Bind IP" on whichever VPN
 * is active, so a different VPN app or a reconnect that comes up as tun1
 * instead of tun0 doesn't need the user. (Android runs one VPN at a time.)
 * While no VPN is up, "Bind IP" keeps the last VPN's interface, which doesn't
 * exist, so the core can't send anything ([BindNetworkEnforcer] holds the rest
 * of the process).
 *
 * Turned off, it puts back the three values from before it was turned on.
 *
 * Writes the user's values: while sleeping (bind to 127.0.0.1, see
 * [BiglyBTManager.isBindToLocalHost]) only the cached "android." copies, which
 * the next start applies.
 */
class VpnKillSwitch(context: Context, private val isSleeping: () -> Boolean) {
	private val cm = context.getSystemService(
		Context.CONNECTIVITY_SERVICE) as ConnectivityManager

	/** Connected VPN networks and their interface names */
	private val vpns = LinkedHashMap<Network, String>()

	fun start() {
		// Applies a change made while this wasn't listening, e.g. ADB control
		// before the core started
		onToggled(COConfigurationManager.getBooleanParameter(PARAM_ENABLED))
		COConfigurationManager.addParameterListener(PARAM_ENABLED) {
			onToggled(COConfigurationManager.getBooleanParameter(PARAM_ENABLED))
		}
		val request = NetworkRequest.Builder()
			.addTransportType(NetworkCapabilities.TRANSPORT_VPN)
			.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
			.build()
		cm.registerNetworkCallback(request,
			object : ConnectivityManager.NetworkCallback() {
				override fun onLinkPropertiesChanged(network: Network,
					lp: LinkProperties) {
					val iface = lp.interfaceName ?: return
					synchronized(this@VpnKillSwitch) {
						vpns[network] = iface
						follow()
					}
				}

				override fun onLost(network: Network) {
					synchronized(this@VpnKillSwitch) {
						vpns.remove(network)
					}
				}
			})
	}

	@Synchronized
	private fun onToggled(on: Boolean) {
		if (on == COConfigurationManager.getBooleanParameter(PARAM_APPLIED)) {
			return
		}
		COConfigurationManager.setParameter(PARAM_APPLIED, on)
		if (on) {
			// Remember the user's own values, to put back when turned off
			COConfigurationManager.setParameter(PREV_ENFORCE, userBool(Connection.BCFG_ENFORCE_BIND_IP))
			COConfigurationManager.setParameter(PREV_CHECK, userBool(Connection.BCFG_CHECK_BIND_IP_ON_START))
			COConfigurationManager.setParameter(PREV_BIND_IP, userString(Connection.SCFG_BIND_IP))
			// No VPN known (e.g. turned on over ADB control with the VPN down):
			// never leave Enforce on with an empty Bind IP, which the core treats
			// as 127.0.0.1 but which has no network to hold the process to. A VPN
			// interface name fails closed until follow() sees the real one.
			val tokens = BindNetworks.parse(userString(Connection.SCFG_BIND_IP))
			if (vpns.isEmpty() && (tokens == null || tokens.all { BindNetworks.isLoopback(it) })) {
				setUser(Connection.SCFG_BIND_IP, PLACEHOLDER_INTERFACE)
			}
			setUser(Connection.BCFG_ENFORCE_BIND_IP, true)
			setUser(Connection.BCFG_CHECK_BIND_IP_ON_START, true)
			Log.i(TAG, "on; VPN interfaces up: ${vpns.values}")
			follow()
		} else {
			setUser(Connection.SCFG_BIND_IP,
				COConfigurationManager.getStringParameter(PREV_BIND_IP, ""))
			setUser(Connection.BCFG_CHECK_BIND_IP_ON_START,
				COConfigurationManager.getBooleanParameter(PREV_CHECK, false))
			setUser(Connection.BCFG_ENFORCE_BIND_IP,
				COConfigurationManager.getBooleanParameter(PREV_ENFORCE, false))
			Log.i(TAG, "off; previous kill switch values restored")
		}
		COConfigurationManager.save()
	}

	/** Points "Bind IP" at the active VPN, if on and one is up */
	private fun follow() {
		if (!COConfigurationManager.getBooleanParameter(PARAM_APPLIED)) {
			return
		}
		val iface = vpns.values.lastOrNull() ?: return
		// Not sleeping, the active value counts too: don't trust the cache alone
		if (iface != userString(Connection.SCFG_BIND_IP) || (!isSleeping()
				&& iface != COConfigurationManager.getStringParameter(Connection.SCFG_BIND_IP))) {
			Log.i(TAG, "Bind IP -> $iface (active VPN)")
			setUser(Connection.SCFG_BIND_IP, iface)
			COConfigurationManager.save()
		}
	}

	private fun userBool(name: String) =
		COConfigurationManager.getBooleanParameter(USER + name, false)

	private fun userString(name: String): String =
		COConfigurationManager.getStringParameter(USER + name, "")

	/**
	 * Sets the user's value. Not sleeping: the active value, which
	 * BiglyBTManager copies to the "android." cache. Sleeping: the active
	 * value is sleep mode's 127.0.0.1, so only the cache.
	 */
	private fun setUser(name: String, value: Any) {
		val key = if (isSleeping()) USER + name else name
		when (value) {
			is Boolean -> COConfigurationManager.setParameter(key, value)
			else -> COConfigurationManager.setParameter(key, value as String)
		}
	}

	companion object {
		private const val TAG = "VpnKillSwitch"

		/** BiglyBTManager.PREFIX_USER: the user's own bind values */
		private const val USER = "android."

		/** The toggle (simple settings; also settable over ADB control) */
		const val PARAM_ENABLED = "android.vpnKillSwitch"

		/** Whether [PARAM_ENABLED]'s state has been applied */
		private const val PARAM_APPLIED = "android.vpnKillSwitch.applied"
		private const val PREV_ENFORCE = "android.vpnKillSwitch.prev.enforce"
		private const val PREV_CHECK = "android.vpnKillSwitch.prev.checkOnStart"
		private const val PREV_BIND_IP = "android.vpnKillSwitch.prev.bindIP"

		/** Bind IP while no VPN has been seen: the usual VPN interface name */
		private const val PLACEHOLDER_INTERFACE = "tun0"

		/**
		 * Turns the kill switch off, the simple setting and a hand-set "Enforce
		 * Bind IP", e.g. from the "waiting for the VPN" notification while the
		 * core start is held (BindNetworkEnforcer lets it start). Bind IP is
		 * kept; without Enforce it no longer blocks anything.
		 */
		@JvmStatic
		fun turnOff() {
			Log.i(TAG, "turned off from the notification")
			// The toggle's listener puts back the values from before it was on...
			COConfigurationManager.setParameter(PARAM_ENABLED, false)
			// ... which may be a hand-set kill switch
			COConfigurationManager.setParameter(Connection.BCFG_ENFORCE_BIND_IP, false)
			COConfigurationManager.setParameter(USER + Connection.BCFG_ENFORCE_BIND_IP, false)
			COConfigurationManager.save()
		}
	}
}
