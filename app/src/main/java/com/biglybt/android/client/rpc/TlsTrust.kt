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

import android.content.Context
import android.content.SharedPreferences
import android.net.http.X509TrustManagerExtensions
import android.util.Log
import com.biglybt.android.client.BiglyBTApp
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result
import okhttp3.internal.tls.OkHostnameVerifier
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * HTTPS trust for connections to remote clients: normal CA + hostname
 * verification, falling back to trust-on-first-use pinning (see
 * [TlsTrustPolicy]).
 *
 * The handshake itself accepts any chain ([HANDSHAKE_TRUST_MANAGER]);
 * the decision is made in [HOSTNAME_VERIFIER], which both OkHttp and
 * HttpsURLConnection run after the handshake and before any request
 * (credentials included) is sent.
 */
object TlsTrust {
	private const val TAG = "TlsTrust"

	private const val PREFS_NAME = "tls_pins"

	/** hostPort -> fingerprint of the rejected (changed) certificate */
	private val lastMismatch = ConcurrentHashMap<String, String>()

	private val PIN_STORE: TlsTrustPolicy.PinStore = object : TlsTrustPolicy.PinStore {
		override fun get(hostPort: String): String? {
			return prefs().getString(hostPort, null)
		}

		override fun put(hostPort: String, fingerprint: String) {
			prefs().edit().putString(hostPort, fingerprint).apply()
		}
	}

	@JvmField
	val HANDSHAKE_TRUST_MANAGER: X509TrustManager = object : X509TrustManager {
		override fun checkClientTrusted(chain: Array<X509Certificate>,
			authType: String) {
		}

		override fun checkServerTrusted(chain: Array<X509Certificate>,
			authType: String) {
			// Decided in HOSTNAME_VERIFIER, which knows the host
		}

		override fun getAcceptedIssuers(): Array<X509Certificate> {
			return arrayOf()
		}
	}

	@JvmField
	val HOSTNAME_VERIFIER: HostnameVerifier = HostnameVerifier { hostname, session ->
		verify(hostname, session)
	}

	private var socketFactory: SSLSocketFactory? = null

	private var systemTrustManager: X509TrustManager? = null

	/** Thrown (as the cause of an RPCException) when a pinned certificate changed */
	open class CertificateChangedException internal constructor(
		@JvmField val hostPort: String,
		@JvmField val oldFingerprint: String?,
		@JvmField val newFingerprint: String)
		: SSLPeerUnverifiedException("Certificate for " + hostPort
			+ " changed. Pinned SHA-256: " + oldFingerprint + ", now: "
			+ newFingerprint)

	@JvmStatic
	@Synchronized
	fun getSocketFactory(): SSLSocketFactory {
		val existing = socketFactory
		if (existing != null) {
			return existing
		}
		try {
			val ctx = SSLContext.getInstance("TLS")
			ctx.init(null, arrayOf<TrustManager>(HANDSHAKE_TRUST_MANAGER),
				SecureRandom())
			val factory = ctx.socketFactory
			socketFactory = factory
			return factory
		} catch (e: Exception) {
			throw RuntimeException(e)
		}
	}

	/**
	 * Returns and clears the pending certificate change for this host:port,
	 * if the last rejected connection to it was a pin mismatch.
	 */
	@JvmStatic
	fun takeCertificateChange(host: String,
		port: Int): CertificateChangedException? {
		val hostPort = TlsTrustPolicy.hostPort(host, port)
		val newFingerprint = lastMismatch.remove(hostPort) ?: return null
		return CertificateChangedException(hostPort, PIN_STORE.get(hostPort),
			newFingerprint)
	}

	/** The user accepted a changed certificate */
	@JvmStatic
	fun trustCertificate(hostPort: String, fingerprint: String) {
		Log.w(TAG, "User trusted new certificate for " + hostPort + ": "
			+ fingerprint)
		PIN_STORE.put(hostPort, fingerprint)
		lastMismatch.remove(hostPort)
	}

	@JvmStatic
	internal fun verify(hostname: String, session: SSLSession): Boolean {
		try {
			val peer = session.peerCertificates
			if (peer.isEmpty() || peer[0] !is X509Certificate) {
				return false
			}
			val chain = Array(peer.size) { peer[it] as X509Certificate }

			val caTrusted = (OkHostnameVerifier.verify(hostname, session)
				&& isSystemTrusted(chain, hostname))

			val port = session.peerPort
			val hostPort = TlsTrustPolicy.hostPort(hostname,
				if (port > 0) port else 443)
			val fingerprint = TlsTrustPolicy.formatFingerprint(
				MessageDigest.getInstance("SHA-256").digest(chain[0].encoded))

			val result = TlsTrustPolicy.decide(caTrusted, hostPort, fingerprint,
				PIN_STORE)
			when (result) {
				Result.PIN_STORED -> Log.i(TAG, "Trusting certificate on first use for "
					+ hostPort + ": " + fingerprint)
				Result.PIN_MISMATCH -> {
					Log.w(TAG, "Certificate for " + hostPort
						+ " does not match the pinned one; got " + fingerprint)
					lastMismatch[hostPort] = fingerprint
				}
				else -> {
				}
			}
			if (TlsTrustPolicy.isAccepted(result)) {
				lastMismatch.remove(hostPort)
				return true
			}
			return false
		} catch (e: Exception) {
			Log.e(TAG, "verify $hostname", e)
			return false
		}
	}

	private fun isSystemTrusted(chain: Array<X509Certificate>,
		hostname: String): Boolean {
		try {
			val tm = getSystemTrustManager()
			try {
				X509TrustManagerExtensions(tm).checkServerTrusted(chain, "GENERIC",
					hostname)
			} catch (notPlatformTrustManager: IllegalArgumentException) {
				tm.checkServerTrusted(chain, "GENERIC")
			}
			return true
		} catch (e: CertificateException) {
			return false
		} catch (e: Exception) {
			Log.e(TAG, "isSystemTrusted", e)
			return false
		}
	}

	@Synchronized
	@Throws(Exception::class)
	private fun getSystemTrustManager(): X509TrustManager {
		val existing = systemTrustManager
		if (existing != null) {
			return existing
		}
		val tmf = TrustManagerFactory.getInstance(
			TrustManagerFactory.getDefaultAlgorithm())
		tmf.init(null as KeyStore?)
		var found: X509TrustManager? = null
		for (tm in tmf.trustManagers) {
			if (tm is X509TrustManager) {
				found = tm
				break
			}
		}
		if (found == null) {
			throw IllegalStateException("No system X509TrustManager")
		}
		systemTrustManager = found
		return found
	}

	private fun prefs(): SharedPreferences {
		return BiglyBTApp.getContext().getSharedPreferences(PREFS_NAME,
			Context.MODE_PRIVATE)
	}
}
