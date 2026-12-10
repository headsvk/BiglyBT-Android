package com.biglybt.android.client.test

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Checks the measurement [VpnKillSwitchTest] relies on: traffic to
 * 127.0.0.1 is not counted by [CoreTestUtils.uidNetworkTxBytes]
 * (it is by [TrafficStats.getUidTxBytes], which is why that isn't used).
 */
@RunWith(AndroidJUnit4::class)
class LeakMeasurementTest {
	@Test
	@Throws(Exception::class)
	fun loopbackTraffic() {
		val uid = Process.myUid()
		val size = 1 shl 20
		CoreTestUtils.shell("appops set " + CoreTestUtils.APP_PKG
			+ " GET_USAGE_STATS allow")
		val before = CoreTestUtils.uidNetworkTxBytes(uid)
		val beforeAll = TrafficStats.getUidTxBytes(uid)
		ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
			val reader = Thread {
				try {
					server.accept().use { s ->
						s.getInputStream().use { input ->
							val buf = ByteArray(65536)
							while (input.read(buf) >= 0) {
							}
						}
					}
				} catch (ignore: Exception) {
				}
			}
			reader.start()
			Socket(server.inetAddress, server.localPort).use { c ->
				c.getOutputStream().use { out ->
					out.write(ByteArray(size))
				}
			}
			reader.join(10_000)
		}
		SystemClock.sleep(2_000)
		val all = TrafficStats.getUidTxBytes(uid) - beforeAll
		val delta = CoreTestUtils.uidNetworkTxBytes(uid) - before
		android.util.Log.i("LeakMeasurementTest", "loopback 1 MiB -> TrafficStats "
			+ all + ", network stats " + delta)
		assertTrue("the 1 MiB was not sent (TrafficStats $all)",
			all >= size)
		assertTrue("network stats count loopback traffic (" + delta
			+ " bytes for 1 MiB); VpnKillSwitchTest would count local traffic as a leak",
			delta < size / 2)
	}
}
