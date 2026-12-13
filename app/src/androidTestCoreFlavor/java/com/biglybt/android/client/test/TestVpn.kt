package com.biglybt.android.client.test

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.biglybt.android.client.test.CoreTestUtils.instr
import com.biglybt.android.client.test.CoreTestUtils.shell
import com.biglybt.android.client.test.CoreTestUtils.waitFor
import org.junit.Assert.assertTrue
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

/**
 * The fake VPN ([KillSwitchTestVpnService], in the test APK, so not BiglyBT's
 * UID), brought up by binding [KillSwitchTestVpnController].
 */
class TestVpn {
	private var conn: ServiceConnection? = null

	/**
	 * Brings the fake VPN up and returns its interface name.
	 *
	 * @param excludeApp the VPN doesn't route BiglyBT (split tunneling)
	 */
	@Throws(Exception::class)
	fun up(excludeApp: Boolean = false): String? {
		val testCtx = instr().context
		shell("appops set " + testCtx.packageName + " ACTIVATE_VPN allow")
		val c = object : ServiceConnection {
			override fun onServiceConnected(name: ComponentName, service: IBinder) {
			}

			override fun onServiceDisconnected(name: ComponentName) {
			}
		}
		conn = c
		val intent = Intent().setClassName(testCtx.packageName,
			KillSwitchTestVpnController::class.java.name)
		if (excludeApp) {
			intent.action = KillSwitchTestVpnService.ACTION_TEST_BIND_EXCLUDING_APP
		}
		assertTrue("bind test VPN service",
			testCtx.bindService(intent, c, Context.BIND_AUTO_CREATE))
		waitFor("tun interface", 30_000) { tunName() != null }
		return tunName()
	}

	fun down() {
		val c = conn ?: return
		try {
			instr().context.unbindService(c)
		} catch (ignore: IllegalArgumentException) {
		}
		conn = null
	}

	companion object {
		/** Name of the interface holding the fake VPN's address, or null. */
		@JvmStatic
		@Throws(Exception::class)
		fun tunName(): String? {
			val tunAddr = InetAddress.getByName(KillSwitchTestVpnService.TUN_IPV4)
			for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (Collections.list(ni.inetAddresses).contains(tunAddr)) {
					return ni.name
				}
			}
			return null
		}
	}
}
