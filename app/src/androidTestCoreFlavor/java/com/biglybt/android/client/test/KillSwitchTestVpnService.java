package com.biglybt.android.client.test;

import android.content.Intent;
import android.net.VpnService;
import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;
import java.io.IOException;

/**
 * A VPN that exists only to provide a tun interface for
 * {@link VpnKillSwitchTest}. It routes everything into the tun and drops it.
 * <p/>
 * The VPN is up while the test is bound to this service (with
 * {@link #ACTION_TEST_BIND}) and goes away, taking the tun interface with
 * it, when the test unbinds. Binding avoids the background-start limits on
 * starting a service.
 * <p/>
 * Stays Java: it runs in the test APK's own process, not in BiglyBT's,
 * and the test APK doesn't bundle the Kotlin runtime (AGP leaves out what
 * the app under test already has), so a Kotlin class fails to load here.
 */
public class KillSwitchTestVpnService
	extends VpnService
{
	static final String ACTION_TEST_BIND = "com.biglybt.android.client.test.KILL_SWITCH_VPN";

	/**
	 * Like {@link #ACTION_TEST_BIND}, but the VPN excludes BiglyBT (as a VPN
	 * app's split tunneling would): the tun is up, BiglyBT's traffic isn't
	 * routed into it
	 */
	static final String ACTION_TEST_BIND_EXCLUDING_APP = "com.biglybt.android.client.test.KILL_SWITCH_VPN_EXCLUDING_APP";

	static final String APP_PKG = "com.biglybt.android.client";

	private static boolean isTestBind(Intent intent) {
		return ACTION_TEST_BIND.equals(intent.getAction())
				|| ACTION_TEST_BIND_EXCLUDING_APP.equals(intent.getAction());
	}

	static final String TUN_IPV4 = "10.66.0.2";

	private static final String TAG = "KillSwitchVpn";

	private ParcelFileDescriptor tun;

	private Thread drainThread;

	@Override
	public IBinder onBind(Intent intent) {
		if (!isTestBind(intent)) {
			return super.onBind(intent);
		}
		up(ACTION_TEST_BIND_EXCLUDING_APP.equals(intent.getAction()));
		return new Binder();
	}

	@Override
	public boolean onUnbind(Intent intent) {
		if (isTestBind(intent)) {
			down();
			stopSelf();
		}
		return false;
	}

	@Override
	public void onRevoke() {
		down();
		super.onRevoke();
	}

	@Override
	public void onDestroy() {
		down();
		super.onDestroy();
	}

	private synchronized void up(boolean excludeApp) {
		if (tun != null) {
			return;
		}
		// With the ACTIVATE_VPN appop granted, prepare() needs no user consent:
		// it returns null and makes this package the active VPN app.
		Intent consent = prepare(this);
		if (consent != null) {
			Log.e(TAG, "VPN needs user consent: appops ACTIVATE_VPN not granted");
			return;
		}
		Builder builder = new Builder().setSession("BiglyBT kill switch test").addAddress(
				TUN_IPV4, 32).addRoute("0.0.0.0", 0).addAddress("fd66::2",
						128).addRoute("::", 0).addDnsServer("10.66.0.1").setBlocking(
								true);
		if (excludeApp) {
			try {
				builder.addDisallowedApplication(APP_PKG);
			} catch (android.content.pm.PackageManager.NameNotFoundException e) {
				Log.e(TAG, "addDisallowedApplication", e);
				return;
			}
		}
		tun = builder.establish();
		Log.i(TAG, "up, excluding BiglyBT: " + excludeApp);
		if (tun == null) {
			Log.e(TAG, "establish() returned null");
			return;
		}
		final ParcelFileDescriptor fd = tun;
		drainThread = new Thread(() -> {
			// Read and drop whatever the apps send into the tun
			byte[] buf = new byte[32767];
			long packets = 0;
			try (FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
				while (in.read(buf) >= 0) {
					packets++;
				}
			} catch (IOException ignore) {
				// closed
			}
			Log.i(TAG, "tun closed after " + packets + " packets");
		}, "KillSwitchVpnDrain");
		drainThread.start();
		Log.i(TAG, "VPN up");
	}

	private synchronized void down() {
		if (tun == null) {
			return;
		}
		try {
			tun.close();
		} catch (IOException ignore) {
		}
		tun = null;
		Log.i(TAG, "VPN down");
	}
}
