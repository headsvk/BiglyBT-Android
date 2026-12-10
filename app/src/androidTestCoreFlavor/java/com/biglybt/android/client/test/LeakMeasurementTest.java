package com.biglybt.android.client.test;

import static org.junit.Assert.*;

import android.net.TrafficStats;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Checks the measurement {@link VpnKillSwitchTest} relies on: traffic to
 * 127.0.0.1 is not counted by {@link CoreTestUtils#uidNetworkTxBytes}
 * (it is by {@link TrafficStats#getUidTxBytes}, which is why that isn't used).
 */
@RunWith(AndroidJUnit4.class)
public class LeakMeasurementTest
{
	@Test
	public void loopbackTraffic() throws Exception {
		int uid = Process.myUid();
		final int size = 1 << 20;
		CoreTestUtils.shell("appops set " + CoreTestUtils.APP_PKG
				+ " GET_USAGE_STATS allow");
		long before = CoreTestUtils.uidNetworkTxBytes(uid);
		long beforeAll = TrafficStats.getUidTxBytes(uid);
		try (ServerSocket server = new ServerSocket(0, 1,
				InetAddress.getByName("127.0.0.1"))) {
			Thread reader = new Thread(() -> {
				try (Socket s = server.accept(); InputStream in = s.getInputStream()) {
					byte[] buf = new byte[65536];
					while (in.read(buf) >= 0) {
					}
				} catch (Exception ignore) {
				}
			});
			reader.start();
			try (Socket c = new Socket(server.getInetAddress(), server.getLocalPort());
					OutputStream out = c.getOutputStream()) {
				out.write(new byte[size]);
			}
			reader.join(10_000);
		}
		SystemClock.sleep(2_000);
		long all = TrafficStats.getUidTxBytes(uid) - beforeAll;
		long delta = CoreTestUtils.uidNetworkTxBytes(uid) - before;
		android.util.Log.i("LeakMeasurementTest", "loopback 1 MiB -> TrafficStats "
				+ all + ", network stats " + delta);
		assertTrue("the 1 MiB was not sent (TrafficStats " + all + ")",
				all >= size);
		assertTrue("network stats count loopback traffic (" + delta
				+ " bytes for 1 MiB); VpnKillSwitchTest would count local traffic as a leak",
				delta < size / 2);
	}
}
