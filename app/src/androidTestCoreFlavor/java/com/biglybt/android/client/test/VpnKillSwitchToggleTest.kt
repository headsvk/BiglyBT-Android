package com.biglybt.android.client.test

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biglybt.android.client.test.CoreTestUtils.APP_PKG
import com.biglybt.android.client.test.CoreTestUtils.adbConfig
import com.biglybt.android.client.test.CoreTestUtils.adbConfigGet
import com.biglybt.android.client.test.CoreTestUtils.adbConfigSet
import com.biglybt.android.client.test.CoreTestUtils.setAdbControl
import com.biglybt.android.client.test.CoreTestUtils.setAllowCellData
import com.biglybt.android.client.test.CoreTestUtils.shell
import com.biglybt.android.client.test.CoreTestUtils.startCoreService
import com.biglybt.android.client.test.CoreTestUtils.stopCoreService
import com.biglybt.android.client.test.CoreTestUtils.waitFor
import com.biglybt.android.client.test.CoreTestUtils.waitForCoreUp
import com.biglybt.android.client.test.VpnKillSwitchTest.Companion.VPN_KILL_SWITCH
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The simple "VPN kill switch" setting (VpnKillSwitch, core process): turning
 * it on sets Enforce Bind IP and Check Bind IP On Start, Bind IP follows the
 * active VPN's interface whatever it's called, and turning it off puts back
 * the values from before. (That the kill switch then blocks traffic is
 * VpnKillSwitchTest's job.)
 */
@RunWith(AndroidJUnit4::class)
class VpnKillSwitchToggleTest {
	private val vpn = TestVpn()

	private var adbControlWas = false

	private var allowCellDataWas = false

	@Before
	fun setUp() {
		adbControlWas = setAdbControl(true)
		allowCellDataWas = setAllowCellData(true)
	}

	@After
	fun tearDown() {
		vpn.down()
		stopCoreService()
		setAdbControl(adbControlWas)
		setAllowCellData(allowCellDataWas)
	}

	@Test
	fun followsActiveVpnAndRestoresPreviousValues() {
		val uid = Process.myUid()
		// VPN up for the start: an earlier test may have left a kill switch
		// on, which holds the core start while the VPN is down
		stopCoreService()
		vpn.up()
		startCoreService()
		waitForCoreUp(uid)
		adbConfigSet(VPN_KILL_SWITCH, "false")
		// The user's own values from before; "eth9" stands for an interface
		// name that's stale, like the previous VPN's tun0 when it's now tun1
		adbConfigSet("Bind IP", "eth9")
		adbConfigSet("Enforce Bind IP", "false")
		adbConfigSet("Check Bind IP On Start", "false")
		vpn.down()
		waitFor("tun interface to disappear", 30_000) { TestVpn.tunName() == null }

		// On with no VPN up (the settings screen doesn't allow it, adb does):
		// nothing to bind the process to, so the core restarts and its start is
		// held (BindNetworkEnforcer.whenUnboundWhileRunning). ADB control
		// refuses while the core isn't running.
		val pid = shell("pidof $APP_PKG:core_service").trim()
		adbConfigSet(VPN_KILL_SWITCH, "true")
		waitFor("core restarted into the start hold", 60_000) {
			val now = shell("pidof $APP_PKG:core_service").trim()
			now.isNotEmpty() && now != pid
				&& shell("logcat -d --pid=$now -s BindNetEnforcer").contains("Holding core start")
		}

		// A VPN comes up: Bind IP follows it, the core starts
		val tun = vpn.up()
		waitForCoreUp(uid)
		waitFor("Bind IP to follow the VPN ($tun)", 15_000) { adbConfigGet("Bind IP") == tun }
		assertEquals("Enforce Bind IP", "1", adbConfigGet("Enforce Bind IP"))
		assertEquals("Check Bind IP On Start", "1", adbConfigGet("Check Bind IP On Start"))

		// It stays on the last VPN's interface while the VPN is down
		vpn.down()
		waitFor("tun interface to disappear", 30_000) { TestVpn.tunName() == null }
		assertEquals("Bind IP while the VPN is down", tun, adbConfigGet("Bind IP"))
		assertEquals("Enforce Bind IP while the VPN is down", "1",
			adbConfigGet("Enforce Bind IP"))

		// The setting survives a core restart (with the VPN up: while it's
		// down, the core start is held until it's back)
		val tun2 = vpn.up()
		stopCoreService()
		startCoreService()
		waitForCoreUp(uid)
		assertEquals("setting after restart", "1", adbConfigGet(VPN_KILL_SWITCH))
		assertEquals("Bind IP after restart", tun2, adbConfigGet("Bind IP"))

		// Off: the values from before come back
		adbConfigSet(VPN_KILL_SWITCH, "false")
		waitFor("Bind IP restored", 10_000) { adbConfigGet("Bind IP") == "eth9" }
		assertEquals("Enforce Bind IP restored", "0", adbConfigGet("Enforce Bind IP"))
		assertEquals("Check Bind IP On Start restored", "0",
			adbConfigGet("Check Bind IP On Start"))
	}

	/**
	 * Hand-set kill switch values reset to their defaults (ADB control reset,
	 * or RPC config-set with null), then the setting turned on with a VPN up:
	 * Bind IP must become the VPN's interface. Found on the Shield: the user
	 * values' cache ignored the String default of a reset Bind IP and kept
	 * the old value, the setting compared against that stale copy and left
	 * the active Bind IP empty (the core on 127.0.0.1).
	 */
	@Test
	fun resetToDefaultThenOn_bindIpFollowsVpn() {
		val uid = Process.myUid()
		stopCoreService()
		val tun = vpn.up()
		startCoreService()
		waitForCoreUp(uid)
		adbConfigSet(VPN_KILL_SWITCH, "false")
		// The old hand-set kill switch, on the same interface as the VPN
		adbConfigSet("Bind IP", tun)
		adbConfigSet("Enforce Bind IP", "true")
		waitFor("user values cached", 10_000) { adbConfigGet("android.Bind IP") == tun }

		// Cleared by resetting to the defaults
		adbConfig("reset", "Enforce Bind IP", null)
		adbConfig("reset", "Bind IP", null)
		assertEquals("Bind IP after reset", "", adbConfigGet("Bind IP"))
		waitFor("reset cached", 10_000) { adbConfigGet("android.Bind IP").isEmpty() }
		assertEquals("cached Enforce after reset", "0", adbConfigGet("android.Enforce Bind IP"))

		adbConfigSet(VPN_KILL_SWITCH, "true")
		waitFor("Bind IP to follow the VPN ($tun)", 15_000) { adbConfigGet("Bind IP") == tun }
		assertEquals("Enforce Bind IP", "1", adbConfigGet("Enforce Bind IP"))

		// Off: back to the defaults, not to the stale hand-set values
		adbConfigSet(VPN_KILL_SWITCH, "false")
		waitFor("Bind IP restored", 10_000) { adbConfigGet("Bind IP").isEmpty() }
		assertEquals("Enforce Bind IP restored", "0", adbConfigGet("Enforce Bind IP"))
	}
}
