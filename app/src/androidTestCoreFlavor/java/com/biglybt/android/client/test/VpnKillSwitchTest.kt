package com.biglybt.android.client.test

import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biglybt.android.client.test.CoreTestUtils.APP_PKG
import com.biglybt.android.client.test.CoreTestUtils.TAG_SYSTEM_DNS
import com.biglybt.android.client.test.CoreTestUtils.adbConfigGet
import com.biglybt.android.client.test.CoreTestUtils.adbConfigSet
import com.biglybt.android.client.test.CoreTestUtils.instr
import com.biglybt.android.client.test.CoreTestUtils.procHex
import com.biglybt.android.client.test.CoreTestUtils.setAdbControl
import com.biglybt.android.client.test.CoreTestUtils.setAllowCellData
import com.biglybt.android.client.test.CoreTestUtils.shell
import com.biglybt.android.client.test.CoreTestUtils.sockets
import com.biglybt.android.client.test.CoreTestUtils.splitWhitespace
import com.biglybt.android.client.test.CoreTestUtils.startCoreService
import com.biglybt.android.client.test.CoreTestUtils.stopCoreService
import com.biglybt.android.client.test.CoreTestUtils.uidNetworkTxBytes
import com.biglybt.android.client.test.CoreTestUtils.waitFor
import com.biglybt.android.client.test.CoreTestUtils.waitForCoreUp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * VPN kill switch: with "Bind IP" set to the VPN's tun interface and "Enforce
 * Bind IP" on, BiglyBT must send nothing once the VPN goes away, and must use
 * the VPN again when it comes back.
 *
 * A fake VPN ([KillSwitchTestVpnService], in the test APK, so not
 * BiglyBT's UID) provides the tun interface. Leaks are measured with
 * [CoreTestUtils.uidNetworkTxBytes]: bytes BiglyBT's UID sends on real
 * networks (Wi-Fi, mobile), including DNS queries the system resolver makes on
 * its behalf, excluding loopback (see [LeakMeasurementTest]).
 *
 * [enforceBindIp_coreStartedWhileVpnDown_waitsForVpn] covers the core
 * starting while the VPN is already down: its start must be held until the
 * VPN is up (see BindNetworkEnforcer.awaitBindNetwork).
 *
 * [enforceBindIp_noTrafficAfterVpnDrops] turns the kill switch on with the
 * simple "VPN kill switch" setting (VpnKillSwitch), the held-start test with
 * the Full Settings values. VpnKillSwitchToggleTest covers the setting's own
 * logic.
 *
 * [control_withoutEnforce_trafficLeaks] runs the same scenario without
 * "Enforce Bind IP" and must see traffic, which shows the measurement can
 * detect a leak at all.
 */
@RunWith(AndroidJUnit4::class)
class VpnKillSwitchTest {
	private val vpn = TestVpn()

	private var adbControlWas = false

	private var allowCellDataWas = false

	@Before
	fun setUp() {
		adbControlWas = setAdbControl(true)
		// Without the test VPN, CI's emulator is on mobile data: don't let the
		// core sleep there (except in the sleep mode test)
		allowCellDataWas = setAllowCellData(true)
	}

	@Test
	@Throws(Exception::class)
	fun enforceBindIp_noTrafficAfterVpnDrops() {
		val leaked = runScenario(true)
		assertEquals("Bytes sent by BiglyBT after the VPN went down", 0L, leaked)
	}

	@Test
	@Throws(Exception::class)
	fun control_withoutEnforce_trafficLeaks() {
		val leaked = runScenario(false)
		assertTrue("Control: without Enforce Bind IP, BiglyBT should fall back "
			+ "to other interfaces and send traffic (got " + leaked
			+ " bytes). If this fails the leak measurement is not working.",
			leaked > 0)
	}

	/**
	 * The core starts while the VPN is already down (e.g. after a reboot, or
	 * the VPN app is slow). There is no VPN network to bind the process to, so
	 * the core start must be held until the VPN is up, and then go ahead.
	 */
	@Test
	@Throws(Exception::class)
	fun enforceBindIp_coreStartedWhileVpnDown_waitsForVpn() {
		heldStart(false)
	}

	/**
	 * As [enforceBindIp_coreStartedWhileVpnDown_waitsForVpn], with the core in
	 * sleep mode (Bind IP 127.0.0.1) because the network is mobile data and
	 * that isn't allowed. The user's kill switch must still hold the start:
	 * sleep mode only binds the core's own sockets, not its DNS lookups or
	 * library sockets.
	 */
	@Test
	@Throws(Exception::class)
	fun enforceBindIp_sleepMode_coreStartedWhileVpnDown_waitsForVpn() {
		try {
			heldStart(true)
		} finally {
			shell("svc wifi enable")
		}
	}

	@Throws(Exception::class)
	private fun heldStart(sleeping: Boolean) {
		val uid = Process.myUid()
		shell("appops set " + instr().context.packageName
			+ " ACTIVATE_VPN allow")
		shell("appops set $APP_PKG GET_USAGE_STATS allow")

		stopCoreService()
		val tun = vpn.up()
		startCoreService()
		waitForCoreUp(uid)
		adbConfigSet(VPN_KILL_SWITCH, "false")
		adbConfigSet("Bind IP", tun)
		adbConfigSet("Enforce Bind IP", "true")
		adbConfigSet("Check Bind IP On Start", "true")
		stopCoreService()
		vpn.down()
		waitFor("tun interface to disappear", 30_000) { TestVpn.tunName() == null }

		if (sleeping) {
			setAllowCellData(false)
			shell("svc wifi disable")
			assumeTrue("needs mobile data once Wi-Fi is off",
				waitForMobileDefaultNetwork())
		}

		val netStart = uidNetworkTxBytes(uid)
		val dnsStart = uidNetworkTxBytes(uid, TAG_SYSTEM_DNS)
		Log.i(TAG, HELD_MARKER)
		startCoreService()
		// This test runs in BiglyBT's UI process: its reports to
		// rpc.biglybt.com must be held too
		com.biglybt.android.client.AnalyticsTracker.getInstance().logEvent(
			"VpnKillSwitchTest")
		waitFor("core service process", 30_000) {
			shell("pidof $APP_PKG:core_service").trim().isNotEmpty()
		}
		val heldStart = SystemClock.elapsedRealtime()
		val heldPeers = java.util.LinkedHashSet<String>()
		val tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4)
		var lastLogged = 0L
		var tick = 0
		while (SystemClock.elapsedRealtime() - heldStart < HELD_WINDOW_MS) {
			SystemClock.sleep(1_000)
			for (l in sockets(uid, "tcp", "tcp6", "udp", "udp6")) {
				val f = splitWhitespace(l)
				if (!f[3].matches(Regex("[0:]+")) && !f[3].contains("0100007F:")) {
					heldPeers.add(f[0] + " " + f[2] + " -> " + f[3] + " st=" + f[4])
				}
			}
			// Leftovers of the previous core's VPN connections (any owner)
			for (t in arrayOf("tcp", "tcp6")) {
				for (l in shell("cat /proc/net/$t").split("\n")) {
					if (l.contains("$tunHex:")) {
						heldPeers.add("leftover " + t + " " + l.trim())
					}
				}
			}
			if (++tick % 5 == 0) {
				val now = uidNetworkTxBytes(uid) - netStart
				if (now != lastLogged) {
					Log.w(TAG, "held t+" + tick + "s: " + now + " bytes on networks")
					lastLogged = now
				}
			}
		}
		for (p in heldPeers) {
			Log.i(TAG, "held, socket: $p")
		}

		assertTrue("Core service process still alive while held",
			shell("pidof $APP_PKG:core_service").trim().isNotEmpty())
		assertTrue("Core started (web UI listening) although the VPN is down",
			sockets(uid, "tcp", "tcp6").none { l ->
				val f = splitWhitespace(l)
				f[2].endsWith(":2385") && f[4] == "0A"
			})
		val leaked = uidNetworkTxBytes(uid) - netStart
		Log.i(TAG, "core held with VPN down: leaked=" + leaked + ", of which DNS "
			+ (uidNetworkTxBytes(uid, TAG_SYSTEM_DNS) - dnsStart))
		assertEquals("Bytes sent by BiglyBT while its start was held", 0L, leaked)
		if (sleeping) {
			// Otherwise this proves nothing about sleep mode
			val log = shell("logcat -d").substringAfterLast(HELD_MARKER)
			assertTrue("core config built for sleep mode",
				log.contains("buildCustomFile: setting binding to localhost only"))
		}

		// VPN back: the core must start and use it (in sleep mode it starts,
		// bound to 127.0.0.1)
		assertEquals("tun interface name after reconnecting", tun, vpn.up())
		waitForCoreUp(uid)
		if (!sleeping) {
			waitForTrafficThroughVpn(uid, "after the VPN came up")
		}
	}

	/** Waits up to 30 s for the default network to be mobile data */
	private fun waitForMobileDefaultNetwork(): Boolean {
		val cm = instr().targetContext.getSystemService(
			android.content.Context.CONNECTIVITY_SERVICE)
			as android.net.ConnectivityManager
		val end = SystemClock.elapsedRealtime() + 30_000
		while (SystemClock.elapsedRealtime() < end) {
			val caps = cm.getNetworkCapabilities(cm.activeNetwork)
			if (caps != null && caps.hasTransport(
					android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
				&& !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
				return true
			}
			SystemClock.sleep(500)
		}
		return false
	}

	@After
	fun tearDown() {
		vpn.down()
		stopCoreService()
		setAdbControl(adbControlWas)
		setAllowCellData(allowCellDataWas)
	}

	@Throws(Exception::class)
	private fun runScenario(enforce: Boolean): Long {
		val uid = Process.myUid()
		shell("appops set " + instr().context.packageName
			+ " ACTIVATE_VPN allow")
		// NetworkStatsManager access for uidNetworkTxBytes
		shell("appops set $APP_PKG GET_USAGE_STATS allow")

		stopCoreService()
		val tun = vpn.up()
		Log.i(TAG, "VPN up on $tun; enforce=$enforce")

		// Through the adb control channel (also tests that channel): with
		// enforce, the simple "VPN kill switch" setting; without, the settings
		// a user sets in Full Settings > Connection
		startCoreService()
		waitForCoreUp(uid)
		adbConfigSet(VPN_KILL_SWITCH, "false")
		if (enforce) {
			adbConfigSet(VPN_KILL_SWITCH, "true")
			waitFor("VPN kill switch setting to set Bind IP", 10_000) {
				adbConfigGet("Bind IP") == tun
			}
		} else {
			adbConfigSet("Bind IP", tun)
			adbConfigSet("Enforce Bind IP", "false")
			adbConfigSet("Check Bind IP On Start", "true")
		}
		// ... and restart, as after a reboot: the app rewrites the bind
		// settings at every core start and must keep the user's values
		stopCoreService()
		startCoreService()
		waitForCoreUp(uid)
		assertEquals("Bind IP after restart", tun, adbConfigGet("Bind IP"))
		assertEquals("Enforce Bind IP after restart", if (enforce) "1" else "0",
			adbConfigGet("Enforce Bind IP"))

		val tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4)
		waitFor("BiglyBT sockets bound to the tun address", 180_000) {
			sockets(uid, "tcp", "tcp6", "udp", "udp6").any { l ->
				l.contains("$tunHex:")
			}
		}

		// Sanity: BiglyBT is active and talks through the VPN
		waitForTrafficThroughVpn(uid, "before the VPN dropped")

		vpn.down()
		waitFor("tun interface to disappear", 30_000) { TestVpn.tunName() == null }
		// Bytes on real networks (Wi-Fi, mobile). TrafficStats would
		// also count loopback, and with the bind interface gone the core binds
		// to 127.0.0.1 and talks to itself (see LeakMeasurementTest).
		val netStart = uidNetworkTxBytes(uid)
		val dnsStart = uidNetworkTxBytes(uid, TAG_SYSTEM_DNS)
		val startTime = SystemClock.elapsedRealtime()
		var leaked = 0L
		// Sockets with a remote peer, seen while watching: shows what leaked
		val peers = java.util.LinkedHashSet<String>()
		var tick = 0
		while (SystemClock.elapsedRealtime() - startTime < LEAK_WINDOW_MS) {
			SystemClock.sleep(1_000)
			for (l in sockets(uid, "tcp", "tcp6", "udp", "udp6")) {
				val f = splitWhitespace(l)
				val remote = f[3]
				if (!remote.matches(Regex("[0:]+")) && !remote.contains("0100007F:")) {
					peers.add(f[0] + " " + f[2] + " -> " + remote)
				}
			}
			// The control run only has to show a leak is measurable: stop at the
			// first bytes. With Enforce on, watch the whole window.
			if (++tick % 10 == 0 || !enforce) {
				val now = uidNetworkTxBytes(uid) - netStart
				if (now != leaked) {
					Log.w(TAG, "t+" + (SystemClock.elapsedRealtime() - startTime) / 1000
						+ "s: " + now + " bytes sent on networks since VPN down")
					leaked = now
				}
				if (!enforce && leaked > 0) {
					break
				}
			}
		}
		leaked = uidNetworkTxBytes(uid) - netStart
		Log.i(TAG, "of which DNS sent by the system resolver for BiglyBT: "
			+ (uidNetworkTxBytes(uid, TAG_SYSTEM_DNS) - dnsStart))
		Log.i(TAG, "sockets with a peer while VPN down:\n" + peers.joinToString("\n"))
		val socks = sockets(uid, "tcp", "tcp6", "udp", "udp6")
		Log.i(TAG, "enforce=" + enforce + " leaked=" + leaked + "; sockets:\n"
			+ socks.joinToString("\n"))
		if (enforce) {
			// The kill switch must not stay stuck: once the VPN is back, BiglyBT
			// has to use it again (the process binding moves to the new VPN
			// network, the core rebinds from 127.0.0.1 to the tun address)
			val tunAgain = vpn.up()
			assertEquals("tun interface name after reconnecting", tun, tunAgain)
			waitForTrafficThroughVpn(uid, "after the VPN came back")
		}
		return leaked
	}

	companion object {
		private const val TAG = "VpnKillSwitchTest"

		private const val HELD_MARKER = "held start: starting the core"

		/** VpnKillSwitch.PARAM_ENABLED */
		const val VPN_KILL_SWITCH = "android.vpnKillSwitch"

		/**
		 * How long to watch for leaks after the VPN goes down (the control run
		 * stops at the first leaked bytes)
		 */
		private const val LEAK_WINDOW_MS = 90_000L

		/** How long to watch a held core start */
		private const val HELD_WINDOW_MS = 60_000L

		/**
		 * Waits until one of BiglyBT's sockets is bound to the tun address and has
		 * a remote peer (a TCP connection attempt or a connected UDP socket, such
		 * as a DNS query to the VPN's DNS server). TrafficStats can't show this:
		 * it also counts loopback.
		 */
		private fun waitForTrafficThroughVpn(uid: Int, `when`: String) {
			val tunHex = procHex(KillSwitchTestVpnService.TUN_IPV4)
			waitFor("BiglyBT traffic through the VPN $`when`", 180_000) {
				sockets(uid, "tcp", "tcp6", "udp", "udp6").any { l ->
					val f = splitWhitespace(l)
					f[2].contains("$tunHex:") && !f[3].matches(Regex("[0:]+"))
				}
			}
		}
	}
}
