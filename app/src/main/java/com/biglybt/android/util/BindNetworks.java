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

package com.biglybt.android.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.biglybt.android.client.BiglyBTApp;

import net.grandcentrix.tray.TrayPreferences;

/**
 * Matching the core's "Bind IP" setting (interface names and/or addresses)
 * to Android networks. Used for the VPN kill switch ("Enforce Bind IP").
 */
public final class BindNetworks
{
	/**
	 * App preferences (readable from every process) with the user's own
	 * "Enforce Bind IP" / "Bind IP" (not sleep mode's temporary 127.0.0.1).
	 * Written by the core service ({@link #saveUserBind}).
	 */
	private static final String PREF_USER_ENFORCE_BIND_IP = "killswitch.enforceBindIP";

	private static final String PREF_USER_BIND_IP = "killswitch.bindIP";

	private BindNetworks() {
	}

	/**
	 * @return Bind IP entries, or null if empty. "eth0[1]" (n-th address of
	 *         an interface) becomes "eth0".
	 */
	@Nullable
	public static String[] parse(@Nullable String bindIP) {
		if (bindIP == null || bindIP.trim().isEmpty()) {
			return null;
		}
		String[] tokens = bindIP.trim().split("[;,\\s]+");
		for (int i = 0; i < tokens.length; i++) {
			int bracket = tokens[i].indexOf('[');
			if (bracket > 0) {
				tokens[i] = tokens[i].substring(0, bracket);
			}
		}
		return tokens;
	}

	/**
	 * The user's Bind IP entries if they turned on "Enforce Bind IP", else null
	 */
	@Nullable
	public static String[] userEnforcedBind() {
		TrayPreferences prefs = BiglyBTApp.getAppPreferences().getPreferences();
		if (!prefs.getBoolean(PREF_USER_ENFORCE_BIND_IP, false)) {
			return null;
		}
		return parse(prefs.getString(PREF_USER_BIND_IP, ""));
	}

	public static void saveUserBind(boolean enforce, @Nullable String bindIP) {
		TrayPreferences prefs = BiglyBTApp.getAppPreferences().getPreferences();
		prefs.put(PREF_USER_ENFORCE_BIND_IP, enforce);
		prefs.put(PREF_USER_BIND_IP, bindIP == null ? "" : bindIP);
	}

	public static boolean isLoopback(@NonNull String token) {
		return token.equals("lo") || token.equals("localhost")
				|| token.startsWith("127.") || token.equals("::1");
	}

	public static boolean matches(@NonNull LinkProperties lp,
			@NonNull String[] tokens) {
		String iface = lp.getInterfaceName();
		for (String token : tokens) {
			if (token.equals(iface)) {
				return true;
			}
			for (LinkAddress la : lp.getLinkAddresses()) {
				if (token.equals(la.getAddress().getHostAddress())) {
					return true;
				}
			}
		}
		return false;
	}

	/** A connected network matching the Bind IP entries, or null */
	@Nullable
	public static Network find(@NonNull Context context,
			@NonNull String[] tokens) {
		ConnectivityManager cm = (ConnectivityManager) context.getSystemService(
				Context.CONNECTIVITY_SERVICE);
		if (cm == null) {
			return null;
		}
		for (Network network : cm.getAllNetworks()) {
			LinkProperties lp = cm.getLinkProperties(network);
			if (lp != null && matches(lp, tokens)) {
				return network;
			}
		}
		return null;
	}
}
