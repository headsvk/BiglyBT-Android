package com.biglybt.android.client.test;

import static com.biglybt.android.client.test.CoreTestUtils.*;
import static org.junit.Assert.*;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

/**
 * VPN kill switch: with "Bind IP" set to the VPN's tun interface and "Enforce
 * Bind IP" on, BiglyBT must send nothing once the VPN goes away, and must use
 * the VPN again when it comes back.
 * <p/>
 * A fake VPN ({@link KillSwitchTestVpnService}, in the test APK, so not
 * BiglyBT's UID) provides the tun interface. Leaks are measured with
 * {@link CoreTestUtils#uidNetworkTxBytes}: bytes BiglyBT's UID sends on real
 * networks (Wi-Fi, mobile), including DNS queries the system resolver makes on
 * its behalf, excluding loopback (see {@link LeakMeasurementTest}).
 * <p/>
 * {@link #enforceBindIp_coreStartedWhileVpnDown_waitsForVpn} covers the core
 * starting while the VPN is already down: its start must be held until the
 * VPN is up (see BindNetworkEnforcer.awaitBindNetwork).
 * <p/>
 * {@link #control_withoutEnforce_trafficLeaks} runs the same scenario without
 * "Enforce Bind IP" and must see traffic, which shows the measurement can
 * detect a leak at all.
 */
@RunWith(AndroidJUnit4.class)
public class VpnKillSwitchTest
{
	private static final String TAG = "VpnKillSwitchTest";

	/** How long to watch for leaks after the VPN goes down */
	private static final long LEAK_WINDOW_MS = 90_000;

	private ServiceConnection vpnConn;

	private boolean adbControlWas;

	@Before
	public void setUp() {
		adbControlWas = setAdbControl(true);
	}

	@Test
	public void enforceBindIp_noTrafficAfterVpnDrops() throws Exception {
		long leaked = runScenario(true);
		assertEquals("Bytes sent by BiglyBT after the VPN went down", 0, leaked);
	}

	@Test
	public void control_withoutEnforce_trafficLeaks() throws Exception {
		long leaked = runScenario(false);
		assertTrue("Control: without Enforce Bind IP, BiglyBT should fall back "
				+ "to other interfaces and send traffic (got " + leaked
				+ " bytes). If this fails the leak measurement is not working.",
				leaked > 0);
	}

	/**
	 * The core starts while the VPN is already down (e.g. after a reboot, or
	 * the VPN app is slow). There is no VPN network to bind the process to, so
	 * the core start must be held until the VPN is up, and then go ahead.
	 */
	@Test
	public void enforceBindIp_coreStartedWhileVpnDown_waitsForVpn()
			throws Exception {
		int uid = Process.myUid();
		shell("appops set " + instr().getContext().getPackageName()
				+ " ACTIVATE_VPN allow");
		shell("appops set " + APP_PKG + " GET_USAGE_STATS allow");

		stopCoreService();
		String tun = vpnUp();
		startCoreService();
		waitForCoreUp(uid);
		adbConfigSet("Bind IP", tun);
		adbConfigSet("Enforce Bind IP", "true");
		adbConfigSet("Check Bind IP On Start", "true");
		stopCoreService();
		vpnDown();
		waitFor("tun interface to disappear", 30_000, () -> tunName() == null);

		long netStart = uidNetworkTxBytes(uid);
		long dnsStart = uidNetworkTxBytes(uid, TAG_SYSTEM_DNS);
		startCoreService();
		// This test runs in BiglyBT's UI process: its reports to
		// rpc.biglybt.com must be held too
		com.biglybt.android.client.AnalyticsTracker.getInstance().logEvent(
				"VpnKillSwitchTest");
		waitFor("core service process", 30_000,
				() -> !shell("pidof " + APP_PKG + ":core_service").trim().isEmpty());
		long heldStart = SystemClock.elapsedRealtime();
		java.util.Set<String> heldPeers = new java.util.LinkedHashSet<>();
		String tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4);
		long lastLogged = 0;
		int tick = 0;
		while (SystemClock.elapsedRealtime() - heldStart < HELD_WINDOW_MS) {
			SystemClock.sleep(1_000);
			for (String l : sockets(uid, "tcp", "tcp6", "udp", "udp6")) {
				String[] f = l.split("\\s+");
				if (!f[3].matches("[0:]+") && !f[3].contains("0100007F:")) {
					heldPeers.add(f[0] + " " + f[2] + " -> " + f[3] + " st=" + f[4]);
				}
			}
			// Leftovers of the previous core's VPN connections (any owner)
			for (String t : new String[] { "tcp", "tcp6" }) {
				for (String l : shell("cat /proc/net/" + t).split("\n")) {
					if (l.contains(tunHex + ":")) {
						heldPeers.add("leftover " + t + " " + l.trim());
					}
				}
			}
			if (++tick % 5 == 0) {
				long now = uidNetworkTxBytes(uid) - netStart;
				if (now != lastLogged) {
					Log.w(TAG, "held t+" + tick + "s: " + now + " bytes on networks");
					lastLogged = now;
				}
			}
		}
		for (String p : heldPeers) {
			Log.i(TAG, "held, socket: " + p);
		}

		assertTrue("Core service process still alive while held",
				!shell("pidof " + APP_PKG + ":core_service").trim().isEmpty());
		assertTrue("Core started (web UI listening) although the VPN is down",
				sockets(uid, "tcp", "tcp6").stream().noneMatch(l -> {
					String[] f = l.split("\\s+");
					return f[2].endsWith(":2385") && f[4].equals("0A");
				}));
		long leaked = uidNetworkTxBytes(uid) - netStart;
		Log.i(TAG, "core held with VPN down: leaked=" + leaked + ", of which DNS "
				+ (uidNetworkTxBytes(uid, TAG_SYSTEM_DNS) - dnsStart));
		assertEquals("Bytes sent by BiglyBT while its start was held", 0, leaked);

		// VPN back: the core must start and use it
		assertEquals("tun interface name after reconnecting", tun, vpnUp());
		waitForCoreUp(uid);
		waitForTrafficThroughVpn(uid, "after the VPN came up");
	}

	/** How long to watch a held core start */
	private static final long HELD_WINDOW_MS = 60_000;

	@After
	public void tearDown() {
		vpnDown();
		stopCoreService();
		setAdbControl(adbControlWas);
	}

	private long runScenario(boolean enforce) throws Exception {
		int uid = Process.myUid();
		shell("appops set " + instr().getContext().getPackageName()
				+ " ACTIVATE_VPN allow");
		// NetworkStatsManager access for uidNetworkTxBytes
		shell("appops set " + APP_PKG + " GET_USAGE_STATS allow");

		stopCoreService();
		String tun = vpnUp();
		Log.i(TAG, "VPN up on " + tun + "; enforce=" + enforce);

		// Configure the settings a user sets in Full Settings > Connection,
		// through the adb control channel (also tests that channel)
		startCoreService();
		waitForCoreUp(uid);
		adbConfigSet("Bind IP", tun);
		adbConfigSet("Enforce Bind IP", String.valueOf(enforce));
		adbConfigSet("Check Bind IP On Start", "true");
		// ... and restart, as after a reboot: the app rewrites the bind
		// settings at every core start and must keep the user's values
		stopCoreService();
		startCoreService();
		waitForCoreUp(uid);
		assertEquals("Bind IP after restart", tun, adbConfigGet("Bind IP"));
		assertEquals("Enforce Bind IP after restart", enforce ? "1" : "0",
				adbConfigGet("Enforce Bind IP"));

		String tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4);
		waitFor("BiglyBT sockets bound to the tun address", 180_000,
				() -> sockets(uid, "tcp", "tcp6", "udp", "udp6").stream().anyMatch(
						l -> l.contains(tunHex + ":")));

		// Sanity: BiglyBT is active and talks through the VPN
		waitForTrafficThroughVpn(uid, "before the VPN dropped");

		vpnDown();
		waitFor("tun interface to disappear", 30_000, () -> tunName() == null);
		// Bytes on real networks (Wi-Fi, mobile). TrafficStats would
		// also count loopback, and with the bind interface gone the core binds
		// to 127.0.0.1 and talks to itself (see LeakMeasurementTest).
		long netStart = uidNetworkTxBytes(uid);
		long dnsStart = uidNetworkTxBytes(uid, TAG_SYSTEM_DNS);
		long startTime = SystemClock.elapsedRealtime();
		long leaked = 0;
		// Sockets with a remote peer, seen while watching: shows what leaked
		java.util.Set<String> peers = new java.util.LinkedHashSet<>();
		int tick = 0;
		while (SystemClock.elapsedRealtime() - startTime < LEAK_WINDOW_MS) {
			SystemClock.sleep(1_000);
			for (String l : sockets(uid, "tcp", "tcp6", "udp", "udp6")) {
				String[] f = l.split("\\s+");
				String remote = f[3];
				if (!remote.matches("[0:]+") && !remote.contains("0100007F:")) {
					peers.add(f[0] + " " + f[2] + " -> " + remote);
				}
			}
			if (++tick % 10 == 0) {
				long now = uidNetworkTxBytes(uid) - netStart;
				if (now != leaked) {
					Log.w(TAG, "t+" + (SystemClock.elapsedRealtime() - startTime) / 1000
							+ "s: " + now + " bytes sent on networks since VPN down");
					leaked = now;
				}
			}
		}
		leaked = uidNetworkTxBytes(uid) - netStart;
		Log.i(TAG, "of which DNS sent by the system resolver for BiglyBT: "
				+ (uidNetworkTxBytes(uid, TAG_SYSTEM_DNS) - dnsStart));
		Log.i(TAG, "sockets with a peer while VPN down:\n" + String.join("\n", peers));
		List<String> socks = sockets(uid, "tcp", "tcp6", "udp", "udp6");
		Log.i(TAG, "enforce=" + enforce + " leaked=" + leaked + "; sockets:\n"
				+ String.join("\n", socks));
		if (enforce) {
			// The kill switch must not stay stuck: once the VPN is back, BiglyBT
			// has to use it again (the process binding moves to the new VPN
			// network, the core rebinds from 127.0.0.1 to the tun address)
			String tunAgain = vpnUp();
			assertEquals("tun interface name after reconnecting", tun, tunAgain);
			waitForTrafficThroughVpn(uid, "after the VPN came back");
		}
		return leaked;
	}

	/**
	 * Waits until one of BiglyBT's sockets is bound to the tun address and has
	 * a remote peer (a TCP connection attempt or a connected UDP socket, such
	 * as a DNS query to the VPN's DNS server). TrafficStats can't show this:
	 * it also counts loopback.
	 */
	private static void waitForTrafficThroughVpn(int uid, String when) {
		String tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4);
		waitFor("BiglyBT traffic through the VPN " + when, 180_000,
				() -> sockets(uid, "tcp", "tcp6", "udp", "udp6").stream().anyMatch(
						l -> {
							String[] f = l.split("\\s+");
							return f[2].contains(tunHex + ":")
									&& !f[3].matches("[0:]+");
						}));
	}

	/** Brings the fake VPN up and returns its interface name. */
	private String vpnUp() throws Exception {
		Context testCtx = instr().getContext();
		vpnConn = new ServiceConnection() {
			@Override
			public void onServiceConnected(ComponentName name, IBinder service) {
			}

			@Override
			public void onServiceDisconnected(ComponentName name) {
			}
		};
		Intent intent = new Intent().setClassName(testCtx.getPackageName(),
				KillSwitchTestVpnController.class.getName());
		assertTrue("bind test VPN service",
				testCtx.bindService(intent, vpnConn, Context.BIND_AUTO_CREATE));
		waitFor("tun interface", 30_000, () -> tunName() != null);
		return tunName();
	}

	private void vpnDown() {
		if (vpnConn != null) {
			try {
				instr().getContext().unbindService(vpnConn);
			} catch (IllegalArgumentException ignore) {
			}
			vpnConn = null;
		}
	}

	/** Name of the interface holding the fake VPN's address, or null. */
	private static String tunName() throws Exception {
		InetAddress tunAddr = InetAddress.getByName(
				KillSwitchTestVpnService.TUN_IPV4);
		for (NetworkInterface ni : Collections.list(
				NetworkInterface.getNetworkInterfaces())) {
			if (Collections.list(ni.getInetAddresses()).contains(tunAddr)) {
				return ni.getName();
			}
		}
		return null;
	}
}
