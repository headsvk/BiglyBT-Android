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

package com.biglybt.android.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.biglybt.android.client.BiglyBTApp

/**
 * Matching the core's "Bind IP" setting (interface names and/or addresses)
 * to Android networks. Used for the VPN kill switch ("Enforce Bind IP").
 */
object BindNetworks {
	/**
	 * App preferences (readable from every process) with the user's own
	 * "Enforce Bind IP" / "Bind IP" (not sleep mode's temporary 127.0.0.1).
	 * Written by the core service ([saveUserBind]).
	 */
	private const val PREF_USER_ENFORCE_BIND_IP = "killswitch.enforceBindIP"

	private const val PREF_USER_BIND_IP = "killswitch.bindIP"

	private val SPLIT = java.util.regex.Pattern.compile("[;,\\s]+")

	/**
	 * @return Bind IP entries, or null if empty. "eth0[1]" (n-th address of
	 *         an interface) becomes "eth0".
	 */
	@JvmStatic
	fun parse(bindIP: String?): Array<String>? {
		if (bindIP == null || bindIP.trim().isEmpty()) {
			return null
		}
		// Pattern.split (like String.split in Java) drops trailing empty strings
		val tokens: Array<String> = SPLIT.split(bindIP.trim())
		for (i in tokens.indices) {
			val bracket = tokens[i].indexOf('[')
			if (bracket > 0) {
				tokens[i] = tokens[i].substring(0, bracket)
			}
		}
		return tokens
	}

	/**
	 * The user's Bind IP entries if they turned on "Enforce Bind IP", else null
	 */
	@JvmStatic
	fun userEnforcedBind(): Array<String>? {
		val prefs = BiglyBTApp.getAppPreferences().preferences
		if (!prefs.getBoolean(PREF_USER_ENFORCE_BIND_IP, false)) {
			return null
		}
		return parse(prefs.getString(PREF_USER_BIND_IP, ""))
	}

	@JvmStatic
	fun saveUserBind(enforce: Boolean, bindIP: String?) {
		val prefs = BiglyBTApp.getAppPreferences().preferences
		prefs.put(PREF_USER_ENFORCE_BIND_IP, enforce)
		prefs.put(PREF_USER_BIND_IP, bindIP ?: "")
	}

	@JvmStatic
	fun isLoopback(token: String): Boolean {
		return token == "lo" || token == "localhost"
			|| token.startsWith("127.") || token == "::1"
	}

	@JvmStatic
	fun matches(lp: LinkProperties, tokens: Array<String>): Boolean {
		val iface = lp.interfaceName
		for (token in tokens) {
			if (token == iface) {
				return true
			}
			for (la in lp.linkAddresses) {
				if (token == la.address.hostAddress) {
					return true
				}
			}
		}
		return false
	}

	/** Interface name of the connected VPN (e.g. tun0), or null if none */
	@JvmStatic
	fun activeVpnInterface(context: Context): String? {
		val cm = context.getSystemService(
			Context.CONNECTIVITY_SERVICE) as ConnectivityManager? ?: return null
		for (network in cm.allNetworks) {
			val caps = cm.getNetworkCapabilities(network) ?: continue
			if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
				cm.getLinkProperties(network)?.interfaceName?.let { return it }
			}
		}
		return null
	}

	/**
	 * Where this device's own traffic outside the core (the UI process) may go
	 * while the user's VPN kill switch is on.
	 *
	 * @property bindIP the user's Bind IP if the kill switch is on, else null
	 * @property network the kill switch's network if it is on and connected
	 */
	class Route(@JvmField val bindIP: String?, @JvmField val network: Network?) {
		/** Kill switch on and its network down: send nothing */
		val isBlocked: Boolean
			get() = bindIP != null && network == null
	}

	/**
	 * @return the kill switch route for traffic that would otherwise use the
	 *         default network: no kill switch (bindIP null) means the default
	 *         network is fine
	 */
	@JvmStatic
	fun killSwitchRoute(context: Context): Route {
		val tokens = userEnforcedBind() ?: return Route(null, null)
		return Route(tokens.joinToString(";"), find(context, tokens))
	}

	/** A connected network matching the Bind IP entries, or null */
	@JvmStatic
	fun find(context: Context, tokens: Array<String>): Network? {
		val cm = context.getSystemService(
			Context.CONNECTIVITY_SERVICE) as ConnectivityManager? ?: return null
		for (network in cm.allNetworks) {
			val lp = cm.getLinkProperties(network)
			if (lp != null && matches(lp, tokens)) {
				return network
			}
		}
		return null
	}
}
