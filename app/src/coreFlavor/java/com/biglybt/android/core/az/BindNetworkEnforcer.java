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

package com.biglybt.android.core.az;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.biglybt.android.util.BindNetworks;

import java.util.HashMap;
import java.util.Map;

/**
 * OS-level backing for "Enforce Bind IP" in the core's process.
 * <p/>
 * The core binds its own sockets to the "Bind IP" interface, but some traffic
 * doesn't go through those sockets: DNS lookups done by the system resolver
 * (InetAddress), and any library socket that doesn't bind. Measured by
 * VpnKillSwitchTest: with the bind interface (a VPN) gone, those lookups went
 * out over the normal network.
 * <p/>
 * While "Enforce Bind IP" is on, this binds the whole process to the Android
 * network that has the "Bind IP" interface (or address), so all of the
 * process' traffic, DNS included, can only use that network. When that network
 * goes away the process stays bound to it, so traffic fails instead of falling
 * back to another network, until it comes back. Loopback still works.
 */
public final class BindNetworkEnforcer
{
	private static final String TAG = "BindNetEnforcer";

	@NonNull
	private final ConnectivityManager cm;

	private final Map<Network, LinkProperties> networks = new HashMap<>();

	/** Bind IP entries while enforcing, null when not enforcing */
	@Nullable
	private String[] bindTokens;

	/** Network the process is bound to (possibly lost), or null */
	@Nullable
	private Network bound;

	/** Logged that the bind network isn't up (until it is) */
	private boolean warnedNotUp;

	private boolean started;

	public BindNetworkEnforcer(@NonNull Context context) {
		cm = (ConnectivityManager) context.getSystemService(
				Context.CONNECTIVITY_SERVICE);
	}

	/**
	 * @param enforce "Enforce Bind IP"
	 * @param bindIP "Bind IP": interface names and/or addresses, separated by
	 *          ';' (or ',' / whitespace)
	 */
	public synchronized void update(boolean enforce, @Nullable String bindIP) {
		String[] tokens = enforce ? BindNetworks.parse(bindIP) : null;
		bindTokens = tokens;
		if (tokens != null && !started) {
			start();
		}
		reevaluate();
	}

	private void start() {
		started = true;
		// The default request excludes VPNs (NOT_VPN); the bind interface is
		// usually one
		NetworkRequest request = new NetworkRequest.Builder().removeCapability(
				NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
		cm.registerNetworkCallback(request,
				new ConnectivityManager.NetworkCallback() {
					@Override
					public void onLinkPropertiesChanged(@NonNull Network network,
							@NonNull LinkProperties lp) {
						synchronized (BindNetworkEnforcer.this) {
							networks.put(network, lp);
							reevaluate();
						}
					}

					@Override
					public void onLost(@NonNull Network network) {
						synchronized (BindNetworkEnforcer.this) {
							networks.remove(network);
							reevaluate();
						}
					}
				});
	}

	/**
	 * Blocks while "Enforce Bind IP" is on and the bind network hasn't been up
	 * since this process started (e.g. the core starts while the VPN is down).
	 * Nothing can be bound then, so system resolver DNS could leak; the caller
	 * holds the core start instead. Returns once the process is bound, or
	 * "Enforce Bind IP" is turned off, or Bind IP is loopback only (sleep mode,
	 * which has no network to wait for).
	 *
	 * @param waiting called with the Bind IP when waiting starts, and with null
	 *          when it ends
	 */
	public synchronized void awaitBindNetwork(
			@NonNull WaitListener waiting) throws InterruptedException {
		boolean waited = false;
		try {
			while (mustWait()) {
				if (!waited) {
					waited = true;
					String what = String.join(";", bindTokens);
					Log.w(TAG, "Holding core start until " + what + " is up");
					waiting.onWaiting(what);
				}
				wait();
			}
		} finally {
			if (waited) {
				Log.i(TAG, "Bind network wait over; bound to " + bound);
				waiting.onWaiting(null);
			}
		}
	}

	public interface WaitListener
	{
		void onWaiting(@Nullable String bindIP);
	}

	private boolean mustWait() {
		String[] tokens = bindTokens;
		if (tokens == null || bound != null) {
			return false;
		}
		for (String token : tokens) {
			if (!BindNetworks.isLoopback(token)) {
				return true;
			}
		}
		return false;
	}

	private void reevaluate() {
		reevaluateBinding();
		notifyAll();
	}

	private void reevaluateBinding() {
		String[] tokens = bindTokens;
		if (tokens == null) {
			if (bound != null) {
				cm.bindProcessToNetwork(null);
				Log.i(TAG, "Enforce Bind IP off: process no longer bound");
				bound = null;
			}
			return;
		}

		for (Map.Entry<Network, LinkProperties> e : networks.entrySet()) {
			if (BindNetworks.matches(e.getValue(), tokens)) {
				Network network = e.getKey();
				warnedNotUp = false;
				if (!network.equals(bound)) {
					boolean ok = cm.bindProcessToNetwork(network);
					Log.i(TAG, "Bound process to " + e.getValue().getInterfaceName()
							+ " (" + network + "): " + ok);
					if (ok) {
						bound = network;
					}
				}
				return;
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
			warnedNotUp = true;
			Log.w(TAG, "Bind network for " + String.join(";", tokens)
					+ " not up yet; process not bound");
		}
	}
}
