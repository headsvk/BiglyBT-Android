package com.biglybt.android.client.test;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;
import androidx.test.platform.app.InstrumentationRegistry;

import com.biglybt.android.client.BiglyBTApp;
import com.biglybt.android.client.CorePrefs;
import com.biglybt.android.client.IBiglyCoreInterface;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.grandcentrix.tray.TrayPreferences;

/**
 * Starting, configuring and inspecting the BiglyBT core service from an
 * instrumented test, without going through the UI.
 */
final class CoreTestUtils
{
	static final String APP_PKG = "com.biglybt.android.client";

	private static final String SERVICE = APP_PKG
			+ "/com.biglybt.android.client.service.BiglyBTService";

	private CoreTestUtils() {
	}

	static Instrumentation instr() {
		return InstrumentationRegistry.getInstrumentation();
	}

	/**
	 * Runs a script with sh as the shell user and returns its output. Unlike
	 * {@link #shell(String)}, quoting works (executeShellCommand splits on
	 * spaces).
	 */
	static String shellScript(String script) {
		ParcelFileDescriptor[] pfds = instr().getUiAutomation().executeShellCommandRw(
				"sh");
		try (OutputStream in = new ParcelFileDescriptor.AutoCloseOutputStream(
				pfds[1])) {
			in.write((script + "\nexit\n").getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
		try (InputStream out = new ParcelFileDescriptor.AutoCloseInputStream(
				pfds[0])) {
			ByteArrayOutputStream buf = new ByteArrayOutputStream();
			byte[] b = new byte[8192];
			int n;
			while ((n = out.read(b)) >= 0) {
				buf.write(b, 0, n);
			}
			return buf.toString("UTF-8");
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Turns BiglyBT's adb control channel (AdbControlProvider) on or off.
	 * This test runs in BiglyBT's own process, so it can set the pref
	 * directly.
	 *
	 * @return the previous value
	 */
	static boolean setAdbControl(boolean on) {
		TrayPreferences prefs = BiglyBTApp.getAppPreferences().getPreferences();
		boolean was = prefs.getBoolean(CorePrefs.PREF_CORE_ADB_CONTROL, false);
		prefs.put(CorePrefs.PREF_CORE_ADB_CONTROL, on);
		return was;
	}

	/**
	 * Calls the adb control channel the way a developer would, with
	 * "adb shell content call" (as the shell user).
	 *
	 * @return the result line, e.g. "Result: Bundle[{ok=true, ..., value=tun0, ...}]"
	 */
	static String adbConfig(String method, String key, String value) {
		String cmd = "content call --uri content://" + APP_PKG + ".adbcontrol"
				+ " --method " + method + " --arg '" + key + "'"
				+ (value == null ? "" : " --extra 'value:s:" + value + "'");
		String out = shellScript(cmd).trim();
		if (!out.contains("ok=true")) {
			throw new AssertionError("adb control " + method + " " + key + ": " + out);
		}
		return out;
	}

	static void adbConfigSet(String key, String value) {
		adbConfig("set", key, value);
	}

	/** The key's value as text (booleans are 0/1) */
	static String adbConfigGet(String key) {
		Matcher m = Pattern.compile("[{ ]value=([^,}]*)").matcher(
				adbConfig("get", key, null));
		if (!m.find()) {
			throw new AssertionError("no value for " + key);
		}
		return m.group(1);
	}

	/** Runs a command as the shell user and returns its output. */
	static String shell(String cmd) {
		ParcelFileDescriptor pfd = instr().getUiAutomation().executeShellCommand(
				cmd);
		try (InputStream in = new FileInputStream(pfd.getFileDescriptor())) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) >= 0) {
				out.write(buf, 0, n);
			}
			return out.toString("UTF-8");
		} catch (IOException e) {
			throw new RuntimeException(e);
		} finally {
			try {
				pfd.close();
			} catch (IOException ignore) {
			}
		}
	}

	private static Intent serviceIntent(String action) {
		return new Intent(action).setComponent(
				ComponentName.unflattenFromString(SERVICE));
	}

	/** Starts the service from BiglyBT's own UID (it isn't exported). */
	static void startCoreService() {
		ContextCompat.startForegroundService(instr().getTargetContext(),
				serviceIntent("com.biglybt.android.client.START_SERVICE"));
	}

	static void stopCoreService() {
		if (!shell("pidof " + APP_PKG + ":core_service").trim().isEmpty()) {
			ContextCompat.startForegroundService(instr().getTargetContext(),
					serviceIntent("com.biglybt.android.client.STOP_SERVICE"));
		}
		waitFor("core service process to exit", 60_000,
				() -> shell("pidof " + APP_PKG + ":core_service").trim().isEmpty());
	}

	/**
	 * Waits until the core is fully up: its web UI listens on port 9093.
	 * Config calls before that are ignored by the service.
	 */
	static void waitForCoreUp(int uid) {
		waitFor("core web UI on port 9093", 180_000,
				() -> sockets(uid, "tcp", "tcp6").stream().anyMatch(
						l -> l.split("\\s+")[2].endsWith(":2385")
								&& l.split("\\s+")[4].equals("0A")));
	}

	/** A bound core interface. Close it to unbind. */
	static final class CoreBinding
		implements AutoCloseable
	{
		final IBiglyCoreInterface core;

		private final ServiceConnection conn;

		CoreBinding(IBiglyCoreInterface core, ServiceConnection conn) {
			this.core = core;
			this.conn = conn;
		}

		@Override
		public void close() {
			try {
				instr().getTargetContext().unbindService(conn);
			} catch (IllegalArgumentException ignore) {
			}
		}
	}

	static CoreBinding bindCore() throws InterruptedException {
		Context ctx = instr().getTargetContext();
		BlockingQueue<IBinder> q = new ArrayBlockingQueue<>(1);
		ServiceConnection conn = new ServiceConnection() {
			@Override
			public void onServiceConnected(ComponentName name, IBinder service) {
				q.offer(service);
			}

			@Override
			public void onServiceDisconnected(ComponentName name) {
			}
		};
		Intent intent = new Intent().setComponent(
				ComponentName.unflattenFromString(SERVICE));
		if (!ctx.bindService(intent, conn, 0)) {
			throw new AssertionError("bindService(BiglyBTService) failed");
		}
		IBinder binder = q.poll(60, TimeUnit.SECONDS);
		if (binder == null) {
			throw new AssertionError("BiglyBTService did not bind");
		}
		return new CoreBinding(IBiglyCoreInterface.Stub.asInterface(binder),
				conn);
	}

	/** Lines of /proc/net/{tcp,tcp6,udp,udp6} owned by the given uid. */
	static List<String> sockets(int uid, String... tables) {
		List<String> result = new ArrayList<>();
		for (String table : tables) {
			for (String line : shell("cat /proc/net/" + table).split("\n")) {
				String[] f = line.trim().split("\\s+");
				if (f.length > 7 && f[7].equals(Integer.toString(uid))) {
					result.add(table + " " + line.trim());
				}
			}
		}
		return result;
	}

	/**
	 * Bytes the uid has sent on real networks (mobile and Wi-Fi), as
	 * Android's data usage accounting sees them: loopback and VPN traffic are
	 * not included; DNS the system resolves for the uid is. Needs the
	 * GET_USAGE_STATS appop for BiglyBT.
	 */
	static long uidNetworkTxBytes(int uid) {
		return uidNetworkTxBytes(uid, null);
	}

	/**
	 * Tag the system DNS resolver puts on queries it sends for an app
	 * (TrafficStats.TAG_SYSTEM_DNS, hidden API)
	 */
	static final int TAG_SYSTEM_DNS = 0xFFFFFF82;

	/**
	 * @param tag only traffic with this socket tag (e.g. {@link #TAG_SYSTEM_DNS}),
	 *            or null for all
	 */
	static long uidNetworkTxBytes(int uid, Integer tag) {
		shell("dumpsys netstats --poll");
		android.app.usage.NetworkStatsManager nsm = instr().getTargetContext().getSystemService(
				android.app.usage.NetworkStatsManager.class);
		long end = System.currentTimeMillis() + 24 * 3600 * 1000L;
		long total = 0;
		for (int type : new int[] {
			android.net.ConnectivityManager.TYPE_MOBILE,
			// queryDetailsForUid supports only these two
			android.net.ConnectivityManager.TYPE_WIFI
		}) {
			try (android.app.usage.NetworkStats ns = tag == null
					? nsm.queryDetailsForUid(type, null, 0, end, uid)
					: nsm.queryDetailsForUidTag(type, null, 0, end, uid, tag)) {
				android.app.usage.NetworkStats.Bucket b = new android.app.usage.NetworkStats.Bucket();
				while (ns.hasNextBucket()) {
					ns.getNextBucket(b);
					total += b.getTxBytes();
				}
			} catch (Exception e) {
				throw new AssertionError("NetworkStatsManager query failed for type "
						+ type, e);
			}
		}
		return total;
	}

	/** /proc/net hex form of an IPv4 address, e.g. 10.66.0.2 -> 0200420A */
	static String procHex(String ipv4) {
		String[] p = ipv4.split("\\.");
		StringBuilder sb = new StringBuilder();
		for (int i = 3; i >= 0; i--) {
			sb.append(String.format("%02X", Integer.parseInt(p[i])));
		}
		return sb.toString();
	}

	interface Condition
	{
		boolean met() throws Exception;
	}

	static void waitFor(String what, long timeoutMs, Condition c) {
		long end = SystemClock.elapsedRealtime() + timeoutMs;
		Exception last = null;
		while (SystemClock.elapsedRealtime() < end) {
			try {
				if (c.met()) {
					return;
				}
			} catch (Exception e) {
				last = e;
			}
			SystemClock.sleep(500);
		}
		throw new AssertionError("Timed out waiting for " + what
				+ (last == null ? "" : " (last error: " + last + ")"));
	}
}
