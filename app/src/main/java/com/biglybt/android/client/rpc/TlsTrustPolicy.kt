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

package com.biglybt.android.client.rpc

import java.util.Locale

/**
 * Trust-on-first-use decision for HTTPS connections to a remote client.
 *
 * A certificate that chains to a system CA and matches the hostname is always
 * accepted. Anything else (typically a self-signed certificate on the remote
 * BiglyBT/Vuze web UI) is pinned by its SHA-256 fingerprint the first time it
 * is seen for a host:port, and must match that pin afterwards.
 *
 * Plain Kotlin (no Android) so it can be unit tested on the JVM.
 */
object TlsTrustPolicy {
	enum class Result {
		/** Valid CA chain and hostname */
		CA_TRUSTED,

		/** No pin yet: certificate pinned now and accepted */
		PIN_STORED,

		/** Certificate matches the stored pin */
		PIN_MATCHED,

		/** Certificate differs from the stored pin: reject */
		PIN_MISMATCH
	}

	interface PinStore {
		/** @return the pinned fingerprint for hostPort, or null */
		fun get(hostPort: String): String?

		fun put(hostPort: String, fingerprint: String)
	}

	@JvmStatic
	fun decide(caTrustedAndHostnameMatches: Boolean, hostPort: String,
		leafFingerprint: String?, store: PinStore): Result {
		if (caTrustedAndHostnameMatches) {
			return Result.CA_TRUSTED
		}
		if (leafFingerprint == null || leafFingerprint.isEmpty()) {
			return Result.PIN_MISMATCH
		}
		synchronized(store) {
			val pinned = store.get(hostPort)
			if (pinned == null) {
				store.put(hostPort, leafFingerprint)
				return Result.PIN_STORED
			}
			return if (pinned.equals(leafFingerprint, ignoreCase = true)) Result.PIN_MATCHED
			else Result.PIN_MISMATCH
		}
	}

	@JvmStatic
	fun isAccepted(result: Result): Boolean {
		return result != Result.PIN_MISMATCH
	}

	@JvmStatic
	fun hostPort(host: String, port: Int): String {
		return host.lowercase(Locale.ROOT) + ":" + port
	}

	/** Uppercase hex with ':' separators, as browsers show fingerprints */
	@JvmStatic
	fun formatFingerprint(digest: ByteArray): String {
		val sb = StringBuilder(digest.size * 3)
		for (i in digest.indices) {
			if (i > 0) {
				sb.append(':')
			}
			sb.append(String.format(Locale.ROOT, "%02X", digest[i].toInt() and 0xff))
		}
		return sb.toString()
	}
}
