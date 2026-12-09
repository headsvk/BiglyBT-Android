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

import android.content.Context;
import android.content.SharedPreferences;
import android.net.http.X509TrustManagerExtensions;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.biglybt.android.client.BiglyBTApp;
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result;

import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.*;

import okhttp3.internal.tls.OkHostnameVerifier;

/**
 * HTTPS trust for connections to remote clients: normal CA + hostname
 * verification, falling back to trust-on-first-use pinning (see
 * {@link TlsTrustPolicy}).
 * <p>
 * The handshake itself accepts any chain ({@link #HANDSHAKE_TRUST_MANAGER});
 * the decision is made in {@link #HOSTNAME_VERIFIER}, which both OkHttp and
 * HttpsURLConnection run after the handshake and before any request
 * (credentials included) is sent.
 */
public final class TlsTrust
{
	private static final String TAG = "TlsTrust";

	private static final String PREFS_NAME = "tls_pins";

	/** hostPort -> fingerprint of the rejected (changed) certificate */
	private static final Map<String, String> lastMismatch = new ConcurrentHashMap<>();

	private static final TlsTrustPolicy.PinStore PIN_STORE = new TlsTrustPolicy.PinStore() {
		@Override
		public String get(String hostPort) {
			return prefs().getString(hostPort, null);
		}

		@Override
		public void put(String hostPort, String fingerprint) {
			prefs().edit().putString(hostPort, fingerprint).apply();
		}
	};

	public static final X509TrustManager HANDSHAKE_TRUST_MANAGER = new X509TrustManager() {
		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) {
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) {
			// Decided in HOSTNAME_VERIFIER, which knows the host
		}

		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return new X509Certificate[0];
		}
	};

	public static final HostnameVerifier HOSTNAME_VERIFIER = TlsTrust::verify;

	private static SSLSocketFactory socketFactory;

	private static X509TrustManager systemTrustManager;

	/** Thrown (as the cause of an RPCException) when a pinned certificate changed */
	public static class CertificateChangedException
		extends SSLPeerUnverifiedException
	{
		@NonNull
		public final String hostPort;

		@NonNull
		public final String newFingerprint;

		@Nullable
		public final String oldFingerprint;

		CertificateChangedException(@NonNull String hostPort,
				@Nullable String oldFingerprint, @NonNull String newFingerprint) {
			super("Certificate for " + hostPort + " changed. Pinned SHA-256: "
					+ oldFingerprint + ", now: " + newFingerprint);
			this.hostPort = hostPort;
			this.oldFingerprint = oldFingerprint;
			this.newFingerprint = newFingerprint;
		}
	}

	private TlsTrust() {
	}

	public static synchronized SSLSocketFactory getSocketFactory() {
		if (socketFactory == null) {
			try {
				SSLContext ctx = SSLContext.getInstance("TLS");
				ctx.init(null, new TrustManager[] {
					HANDSHAKE_TRUST_MANAGER
				}, new SecureRandom());
				socketFactory = ctx.getSocketFactory();
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		}
		return socketFactory;
	}

	/**
	 * Returns and clears the pending certificate change for this host:port,
	 * if the last rejected connection to it was a pin mismatch.
	 */
	@Nullable
	public static CertificateChangedException takeCertificateChange(
			@NonNull String host, int port) {
		String hostPort = TlsTrustPolicy.hostPort(host, port);
		String newFingerprint = lastMismatch.remove(hostPort);
		if (newFingerprint == null) {
			return null;
		}
		return new CertificateChangedException(hostPort, PIN_STORE.get(hostPort),
				newFingerprint);
	}

	/** The user accepted a changed certificate */
	public static void trustCertificate(@NonNull String hostPort,
			@NonNull String fingerprint) {
		Log.w(TAG, "User trusted new certificate for " + hostPort + ": "
				+ fingerprint);
		PIN_STORE.put(hostPort, fingerprint);
		lastMismatch.remove(hostPort);
	}

	static boolean verify(String hostname, SSLSession session) {
		try {
			Certificate[] peer = session.getPeerCertificates();
			if (peer.length == 0 || !(peer[0] instanceof X509Certificate)) {
				return false;
			}
			X509Certificate[] chain = new X509Certificate[peer.length];
			for (int i = 0; i < peer.length; i++) {
				chain[i] = (X509Certificate) peer[i];
			}

			boolean caTrusted = OkHostnameVerifier.INSTANCE.verify(hostname, session)
					&& isSystemTrusted(chain, hostname);

			int port = session.getPeerPort();
			String hostPort = TlsTrustPolicy.hostPort(hostname,
					port > 0 ? port : 443);
			String fingerprint = TlsTrustPolicy.formatFingerprint(
					MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded()));

			Result result = TlsTrustPolicy.decide(caTrusted, hostPort, fingerprint,
					PIN_STORE);
			switch (result) {
				case PIN_STORED:
					Log.i(TAG, "Trusting certificate on first use for " + hostPort
							+ ": " + fingerprint);
					break;
				case PIN_MISMATCH:
					Log.w(TAG, "Certificate for " + hostPort
							+ " does not match the pinned one; got " + fingerprint);
					lastMismatch.put(hostPort, fingerprint);
					break;
				default:
					break;
			}
			if (TlsTrustPolicy.isAccepted(result)) {
				lastMismatch.remove(hostPort);
				return true;
			}
			return false;
		} catch (Exception e) {
			Log.e(TAG, "verify " + hostname, e);
			return false;
		}
	}

	private static boolean isSystemTrusted(X509Certificate[] chain,
			String hostname) {
		try {
			X509TrustManager tm = getSystemTrustManager();
			try {
				new X509TrustManagerExtensions(tm).checkServerTrusted(chain, "GENERIC",
						hostname);
			} catch (IllegalArgumentException notPlatformTrustManager) {
				tm.checkServerTrusted(chain, "GENERIC");
			}
			return true;
		} catch (CertificateException e) {
			return false;
		} catch (Exception e) {
			Log.e(TAG, "isSystemTrusted", e);
			return false;
		}
	}

	private static synchronized X509TrustManager getSystemTrustManager()
			throws Exception {
		if (systemTrustManager == null) {
			TrustManagerFactory tmf = TrustManagerFactory.getInstance(
					TrustManagerFactory.getDefaultAlgorithm());
			tmf.init((KeyStore) null);
			for (TrustManager tm : tmf.getTrustManagers()) {
				if (tm instanceof X509TrustManager) {
					systemTrustManager = (X509TrustManager) tm;
					break;
				}
			}
			if (systemTrustManager == null) {
				throw new IllegalStateException("No system X509TrustManager");
			}
		}
		return systemTrustManager;
	}

	private static SharedPreferences prefs() {
		return BiglyBTApp.getContext().getSharedPreferences(PREFS_NAME,
				Context.MODE_PRIVATE);
	}
}
