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

/**
 * OS-level backing for "Enforce Bind IP" in the core's process.
 *
 * The core binds its own sockets to the "Bind IP" interface, but some traffic
 * doesn't go through those sockets: DNS lookups done by the system resolver
 * (InetAddress), and any library socket that doesn't bind. Measured by
 * VpnKillSwitchTest: with the bind interface (a VPN) gone, those lookups went
 * out over the normal network.
 *
 * While "Enforce Bind IP" is on, this binds the whole process to the Android
 * network that has the "Bind IP" interface (or address), so all of the
 * process' traffic, DNS included, can only use that network. When that network
 * goes away the process stays bound to it, so traffic fails instead of falling
 * back to another network, until it comes back. Loopback still works.
 */
@Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
class BindNetworkEnforcer(context: Context) {
	private val cm: ConnectivityManager = context.getSystemService(
		Context.CONNECTIVITY_SERVICE) as ConnectivityManager

	private val networks = HashMap<Network, LinkProperties>()

	/** Bind IP entries while enforcing, null when not enforcing */
	private var bindTokens: Array<String>? = null

	/** Network the process is bound to (possibly lost), or null */
	private var bound: Network? = null

	/** Logged that the bind network isn't up (until it is) */
	private var warnedNotUp = false

	private var started = false

	/**
	 * @param enforce "Enforce Bind IP"
	 * @param bindIP "Bind IP": interface names and/or addresses, separated by
	 *          ';' (or ',' / whitespace)
	 */
	@Synchronized
	fun update(enforce: Boolean, bindIP: String?) {
		val tokens = if (enforce) BindNetworks.parse(bindIP) else null
		bindTokens = tokens
		if (tokens != null && !started) {
			start()
		}
		reevaluate()
	}

	private fun start() {
		started = true
		// The default request excludes VPNs (NOT_VPN); the bind interface is
		// usually one
		val request = NetworkRequest.Builder().removeCapability(
			NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
		cm.registerNetworkCallback(request,
			object : ConnectivityManager.NetworkCallback() {
				override fun onLinkPropertiesChanged(network: Network,
					lp: LinkProperties) {
					synchronized(this@BindNetworkEnforcer) {
						networks[network] = lp
						reevaluate()
					}
				}

				override fun onLost(network: Network) {
					synchronized(this@BindNetworkEnforcer) {
						networks.remove(network)
						reevaluate()
					}
				}
			})
	}

	/**
	 * Blocks while "Enforce Bind IP" is on and the bind network hasn't been up
	 * since this process started (e.g. the core starts while the VPN is down).
	 * Nothing can be bound then, so system resolver DNS could leak; the caller
	 * holds the core start instead. Returns once the process is bound, or
	 * "Enforce Bind IP" is turned off, or Bind IP is loopback only (sleep mode
	 * without a user kill switch, which has no network to wait for; with one,
	 * BiglyBTManager passes the user's Bind IP).
	 *
	 * @param waiting called with the Bind IP when waiting starts, and with null
	 *          when it ends
	 */
	@Synchronized
	@Throws(InterruptedException::class)
	fun awaitBindNetwork(waiting: WaitListener) {
		var waited = false
		try {
			while (mustWait()) {
				if (!waited) {
					waited = true
					val what = bindTokens!!.joinToString(";")
					Log.w(TAG, "Holding core start until $what is up")
					waiting.onWaiting(what)
				}
				(this as Object).wait()
			}
		} finally {
			if (waited) {
				Log.i(TAG, "Bind network wait over; bound to $bound")
				waiting.onWaiting(null)
			}
		}
	}

	fun interface WaitListener {
		fun onWaiting(bindIP: String?)
	}

	private fun mustWait(): Boolean {
		val tokens = bindTokens
		if (tokens == null || bound != null) {
			return false
		}
		for (token in tokens) {
			if (!BindNetworks.isLoopback(token)) {
				return true
			}
		}
		return false
	}

	private fun reevaluate() {
		reevaluateBinding()
		(this as Object).notifyAll()
	}

	private fun reevaluateBinding() {
		val tokens = bindTokens
		if (tokens == null) {
			if (bound != null) {
				cm.bindProcessToNetwork(null)
				Log.i(TAG, "Enforce Bind IP off: process no longer bound")
				bound = null
			}
			return
		}

		for ((key, value) in networks) {
			if (BindNetworks.matches(value, tokens)) {
				warnedNotUp = false
				if (key != bound) {
					val ok = cm.bindProcessToNetwork(key)
					Log.i(TAG, "Bound process to " + value.interfaceName
						+ " (" + key + "): " + ok)
					if (ok) {
						bound = key
					}
				}
				return
			}
		}

		// The bind network isn't up. If we were bound to it, staying bound to
		// the lost network makes all traffic fail, which is what we want.
		//
		// If it hasn't been up since the process started there is nothing to
		// bind to, and system resolver DNS could go out on another network.
		// (Binding to netd's "unreachable" network would block it, but apps
		// aren't allowed to: bindProcessToNetwork returns false.) So the core
		// isn't started until it is up: see awaitBindNetwork.
		if (bound == null && !warnedNotUp) {
			warnedNotUp = true
			Log.w(TAG, "Bind network for " + tokens.joinToString(";")
				+ " not up yet; process not bound")
		}
	}

	companion object {
		private const val TAG = "BindNetEnforcer"
	}
}
