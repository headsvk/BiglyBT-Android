/*
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place - Suite 330, Boston, MA  02111-1307, USA.
 */

package com.biglybt.android.util

import android.content.Context
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import javax.net.SocketFactory

/**
 * OkHttp for the UI process' own internet traffic (e.g. icons), following
 * the user's VPN kill switch ([BindNetworks.killSwitchRoute]) at every new
 * connection: no kill switch, the default network; kill switch on, only its
 * network (sockets and DNS); kill switch on and its network down, nothing.
 *
 * The core process doesn't need this: BindNetworkEnforcer binds the whole
 * process.
 */
object KillSwitchOkHttp {
	@JvmStatic
	fun apply(context: Context, builder: OkHttpClient.Builder): OkHttpClient.Builder {
		val appContext = context.applicationContext
		return builder.socketFactory(RouteSocketFactory(appContext))
			.dns(RouteDns(appContext))
	}

	private fun blocked(route: BindNetworks.Route): IOException =
		IOException("VPN kill switch on and ${route.bindIP} not connected")

	private class RouteSocketFactory(private val context: Context) : SocketFactory() {
		private fun factory(): SocketFactory {
			val route = BindNetworks.killSwitchRoute(context)
			if (route.isBlocked) {
				throw blocked(route)
			}
			return route.network?.socketFactory ?: getDefault()
		}

		// OkHttp only uses this one, and connects the socket itself
		override fun createSocket(): Socket = factory().createSocket()

		override fun createSocket(host: String, port: Int): Socket =
			factory().createSocket(host, port)

		override fun createSocket(host: String, port: Int, localHost: InetAddress,
			localPort: Int): Socket =
			factory().createSocket(host, port, localHost, localPort)

		override fun createSocket(host: InetAddress, port: Int): Socket =
			factory().createSocket(host, port)

		override fun createSocket(address: InetAddress, port: Int,
			localAddress: InetAddress, localPort: Int): Socket =
			factory().createSocket(address, port, localAddress, localPort)
	}

	private class RouteDns(private val context: Context) : Dns {
		override fun lookup(hostname: String): List<InetAddress> {
			val route = BindNetworks.killSwitchRoute(context)
			if (route.isBlocked) {
				throw UnknownHostException(blocked(route).message)
			}
			val network = route.network ?: return Dns.SYSTEM.lookup(hostname)
			return network.getAllByName(hostname).toList()
		}
	}
}
