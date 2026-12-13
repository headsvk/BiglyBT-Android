package com.biglybt.android.client.test;

import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;

/**
 * Keeps {@link KillSwitchTestVpnService} bound (VPN up) for as long as this
 * service exists, i.e. while {@link VpnKillSwitchTest} is bound to it.
 * <p/>
 * Stays Java: it runs in the test APK's own process, not in BiglyBT's,
 * and the test APK doesn't bundle the Kotlin runtime (AGP leaves out what
 * the app under test already has), so a Kotlin class fails to load here.
 */
public class KillSwitchTestVpnController
	extends Service
{
	private final ServiceConnection vpnConn = new ServiceConnection() {
		@Override
		public void onServiceConnected(ComponentName name, IBinder service) {
		}

		@Override
		public void onServiceDisconnected(ComponentName name) {
		}
	};

	/**
	 * Binding with action {@link KillSwitchTestVpnService#ACTION_TEST_BIND_EXCLUDING_APP}
	 * brings up a VPN that excludes BiglyBT
	 */
	@Override
	public IBinder onBind(Intent intent) {
		String action = KillSwitchTestVpnService.ACTION_TEST_BIND_EXCLUDING_APP.equals(
				intent.getAction()) ? intent.getAction()
						: KillSwitchTestVpnService.ACTION_TEST_BIND;
		bindService(new Intent(action).setClass(this,
				KillSwitchTestVpnService.class), vpnConn, BIND_AUTO_CREATE);
		return new Binder();
	}

	@Override
	public void onDestroy() {
		unbindService(vpnConn);
		super.onDestroy();
	}
}
