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

package com.biglybt.android.client.rpc;

import java.util.Locale;

/**
 * Trust-on-first-use decision for HTTPS connections to a remote client.
 * <p>
 * A certificate that chains to a system CA and matches the hostname is always
 * accepted. Anything else (typically a self-signed certificate on the remote
 * BiglyBT/Vuze web UI) is pinned by its SHA-256 fingerprint the first time it
 * is seen for a host:port, and must match that pin afterwards.
 * <p>
 * Pure Java so it can be unit tested on the JVM.
 */
public final class TlsTrustPolicy
{
	public enum Result {
		/** Valid CA chain and hostname */
		CA_TRUSTED,
		/** No pin yet: certificate pinned now and accepted */
		PIN_STORED,
		/** Certificate matches the stored pin */
		PIN_MATCHED,
		/** Certificate differs from the stored pin: reject */
		PIN_MISMATCH
	}

	public interface PinStore
	{
		/** @return the pinned fingerprint for hostPort, or null */
		String get(String hostPort);

		void put(String hostPort, String fingerprint);
	}

	private TlsTrustPolicy() {
	}

	public static Result decide(boolean caTrustedAndHostnameMatches,
			String hostPort, String leafFingerprint, PinStore store) {
		if (caTrustedAndHostnameMatches) {
			return Result.CA_TRUSTED;
		}
		if (leafFingerprint == null || leafFingerprint.isEmpty()) {
			return Result.PIN_MISMATCH;
		}
		synchronized (store) {
			String pinned = store.get(hostPort);
			if (pinned == null) {
				store.put(hostPort, leafFingerprint);
				return Result.PIN_STORED;
			}
			return pinned.equalsIgnoreCase(leafFingerprint) ? Result.PIN_MATCHED
					: Result.PIN_MISMATCH;
		}
	}

	public static boolean isAccepted(Result result) {
		return result != Result.PIN_MISMATCH;
	}

	public static String hostPort(String host, int port) {
		return host.toLowerCase(Locale.ROOT) + ":" + port;
	}

	/** Uppercase hex with ':' separators, as browsers show fingerprints */
	public static String formatFingerprint(byte[] digest) {
		StringBuilder sb = new StringBuilder(digest.length * 3);
		for (int i = 0; i < digest.length; i++) {
			if (i > 0) {
				sb.append(':');
			}
			sb.append(String.format(Locale.ROOT, "%02X", digest[i] & 0xff));
		}
		return sb.toString();
	}
}
