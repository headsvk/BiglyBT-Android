package com.biglybt.android.client.test

import android.app.Instrumentation
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.biglybt.android.client.BiglyBTApp
import com.biglybt.android.client.CorePrefs
import com.biglybt.android.client.IBiglyCoreInterface
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingQueue
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Starting, configuring and inspecting the BiglyBT core service from an
 * instrumented test, without going through the UI.
 */
internal object CoreTestUtils {
	const val APP_PKG = "com.biglybt.android.client"

	private const val SERVICE = (APP_PKG
		+ "/com.biglybt.android.client.service.BiglyBTService")

	/**
	 * Tag the system DNS resolver puts on queries it sends for an app
	 * (TrafficStats.TAG_SYSTEM_DNS, hidden API)
	 */
	const val TAG_SYSTEM_DNS = 0xFFFFFF82.toInt()

	private val WHITESPACE = Pattern.compile("\\s+")

	/**
	 * Splits like Java's String.split("\\s+") (Kotlin's split(String) is not a
	 * regex split), which drops trailing empty strings.
	 */
	@JvmStatic
	fun splitWhitespace(s: String): Array<String> {
		return WHITESPACE.split(s)
	}

	@JvmStatic
	fun instr(): Instrumentation {
		return InstrumentationRegistry.getInstrumentation()
	}

	/**
	 * Runs a script with sh as the shell user and returns its output. Unlike
	 * [shell], quoting works (executeShellCommand splits on
	 * spaces).
	 */
	@JvmStatic
	fun shellScript(script: String): String {
		val pfds = instr().uiAutomation.executeShellCommandRw("sh")
		try {
			ParcelFileDescriptor.AutoCloseOutputStream(pfds[1]).use { input ->
				input.write((script + "\nexit\n").toByteArray(StandardCharsets.UTF_8))
			}
		} catch (e: IOException) {
			throw RuntimeException(e)
		}
		try {
			ParcelFileDescriptor.AutoCloseInputStream(pfds[0]).use { out ->
				val buf = ByteArrayOutputStream()
				val b = ByteArray(8192)
				var n: Int
				while (out.read(b).also { n = it } >= 0) {
					buf.write(b, 0, n)
				}
				return buf.toString("UTF-8")
			}
		} catch (e: IOException) {
			throw RuntimeException(e)
		}
	}

	/**
	 * Turns BiglyBT's adb control channel (AdbControlProvider) on or off.
	 * This test runs in BiglyBT's own process, so it can set the pref
	 * directly.
	 *
	 * @return the previous value
	 */
	@JvmStatic
	fun setAdbControl(on: Boolean): Boolean {
		val prefs = BiglyBTApp.getAppPreferences().preferences
		val was = prefs.getBoolean(CorePrefs.PREF_CORE_ADB_CONTROL, false)
		prefs.put(CorePrefs.PREF_CORE_ADB_CONTROL, on)
		return was
	}

	/**
	 * "Data transfer over mobile data plan". Off (the default), the core sleeps
	 * (binds to 127.0.0.1) while the default network is mobile, which on CI's
	 * emulator it is once the test VPN is down.
	 *
	 * @return the previous value
	 */
	@JvmStatic
	fun setAllowCellData(on: Boolean): Boolean {
		val prefs = BiglyBTApp.getAppPreferences().preferences
		val was = prefs.getBoolean(CorePrefs.PREF_CORE_ALLOWCELLDATA, false)
		prefs.put(CorePrefs.PREF_CORE_ALLOWCELLDATA, on)
		return was
	}

	/**
	 * Calls the adb control channel the way a developer would, with
	 * "adb shell content call" (as the shell user).
	 *
	 * @return the result line, e.g. "Result: Bundle[{ok=true, ..., value=tun0, ...}]"
	 */
	@JvmStatic
	fun adbConfig(method: String, key: String, value: String?): String {
		val cmd = ("content call --uri content://" + APP_PKG + ".adbcontrol"
			+ " --method " + method + " --arg '" + key + "'"
			+ (if (value == null) "" else " --extra 'value:s:$value'"))
		val out = shellScript(cmd).trim()
		if (!out.contains("ok=true")) {
			throw AssertionError("adb control $method $key: $out")
		}
		return out
	}

	@JvmStatic
	fun adbConfigSet(key: String, value: String?) {
		adbConfig("set", key, value)
	}

	/** The key's value as text (booleans are 0/1) */
	@JvmStatic
	fun adbConfigGet(key: String): String {
		val m = Pattern.compile("[{ ]value=([^,}]*)").matcher(
			adbConfig("get", key, null))
		if (!m.find()) {
			throw AssertionError("no value for $key")
		}
		return m.group(1)!!
	}

	/** Runs a command as the shell user and returns its output. */
	@JvmStatic
	fun shell(cmd: String): String {
		val pfd = instr().uiAutomation.executeShellCommand(cmd)
		try {
			FileInputStream(pfd.fileDescriptor).use { input ->
				val out = ByteArrayOutputStream()
				val buf = ByteArray(8192)
				var n: Int
				while (input.read(buf).also { n = it } >= 0) {
					out.write(buf, 0, n)
				}
				return out.toString("UTF-8")
			}
		} catch (e: IOException) {
			throw RuntimeException(e)
		} finally {
			try {
				pfd.close()
			} catch (ignore: IOException) {
			}
		}
	}

	@JvmStatic
	fun serviceIntent(action: String): Intent {
		return Intent(action).setComponent(
			ComponentName.unflattenFromString(SERVICE))
	}

	/** Starts the service from BiglyBT's own UID (it isn't exported). */
	@JvmStatic
	fun startCoreService() {
		ContextCompat.startForegroundService(instr().targetContext,
			serviceIntent("com.biglybt.android.client.START_SERVICE"))
	}

	@JvmStatic
	fun stopCoreService() {
		if (shell("pidof $APP_PKG:core_service").trim().isNotEmpty()) {
			ContextCompat.startForegroundService(instr().targetContext,
				serviceIntent("com.biglybt.android.client.STOP_SERVICE"))
		}
		waitFor("core service process to exit", 60_000) {
			shell("pidof $APP_PKG:core_service").trim().isEmpty()
		}
	}

	/**
	 * Waits until the core is fully up: its web UI listens on port 9093.
	 * Config calls before that are ignored by the service.
	 */
	@JvmStatic
	fun waitForCoreUp(uid: Int) {
		waitFor("core web UI on port 9093", 180_000) {
			sockets(uid, "tcp", "tcp6").any { l ->
				(splitWhitespace(l)[2].endsWith(":2385")
					&& splitWhitespace(l)[4] == "0A")
			}
		}
	}

	/** A bound core interface. Close it to unbind. */
	class CoreBinding internal constructor(
		@JvmField val core: IBiglyCoreInterface,
		private val conn: ServiceConnection) : AutoCloseable {

		override fun close() {
			try {
				instr().targetContext.unbindService(conn)
			} catch (ignore: IllegalArgumentException) {
			}
		}
	}

	@JvmStatic
	@Throws(InterruptedException::class)
	fun bindCore(): CoreBinding {
		val ctx: Context = instr().targetContext
		val q: BlockingQueue<IBinder> = ArrayBlockingQueue(1)
		val conn = object : ServiceConnection {
			override fun onServiceConnected(name: ComponentName, service: IBinder) {
				q.offer(service)
			}

			override fun onServiceDisconnected(name: ComponentName) {
			}
		}
		val intent = Intent().setComponent(
			ComponentName.unflattenFromString(SERVICE))
		if (!ctx.bindService(intent, conn, 0)) {
			throw AssertionError("bindService(BiglyBTService) failed")
		}
		val binder = q.poll(60, TimeUnit.SECONDS)
			?: throw AssertionError("BiglyBTService did not bind")
		return CoreBinding(IBiglyCoreInterface.Stub.asInterface(binder),
			conn)
	}

	/** Lines of /proc/net/{tcp,tcp6,udp,udp6} owned by the given uid. */
	@JvmStatic
	fun sockets(uid: Int, vararg tables: String): List<String> {
		val result = ArrayList<String>()
		for (table in tables) {
			for (line in shell("cat /proc/net/$table").split("\n")) {
				val f = splitWhitespace(line.trim())
				if (f.size > 7 && f[7] == uid.toString()) {
					result.add(table + " " + line.trim())
				}
			}
		}
		return result
	}

	/**
	 * Bytes the uid has sent on real networks (mobile and Wi-Fi), as
	 * Android's data usage accounting sees them: loopback and VPN traffic are
	 * not included; DNS the system resolves for the uid is. Needs the
	 * GET_USAGE_STATS appop for BiglyBT.
	 *
	 * @param tag only traffic with this socket tag (e.g. [TAG_SYSTEM_DNS]),
	 *            or null for all
	 */
	@JvmStatic
	@JvmOverloads
	fun uidNetworkTxBytes(uid: Int, tag: Int? = null): Long =
		uidNetworkTx(uid, tag)[0]

	/** Packets the uid has sent on real networks, as [uidNetworkTxBytes] */
	@JvmStatic
	@JvmOverloads
	fun uidNetworkTxPackets(uid: Int, tag: Int? = null): Long =
		uidNetworkTx(uid, tag)[1]

	/** [bytes, packets] */
	private fun uidNetworkTx(uid: Int, tag: Int?): LongArray {
		shell("dumpsys netstats --poll")
		val nsm = instr().targetContext.getSystemService(
			NetworkStatsManager::class.java)
		val end = System.currentTimeMillis() + 24 * 3600 * 1000L
		var total = 0L
		var packets = 0L
		for (type in intArrayOf(
			ConnectivityManager.TYPE_MOBILE,
			// queryDetailsForUid supports only these two
			ConnectivityManager.TYPE_WIFI
		)) {
			try {
				val ns: NetworkStats = if (tag == null)
					nsm.queryDetailsForUid(type, null, 0, end, uid)
				else nsm.queryDetailsForUidTag(type, null, 0, end, uid, tag)
				ns.use {
					val b = NetworkStats.Bucket()
					while (ns.hasNextBucket()) {
						ns.getNextBucket(b)
						total += b.txBytes
						packets += b.txPackets
					}
				}
			} catch (e: Exception) {
				throw AssertionError("NetworkStatsManager query failed for type "
					+ type, e)
			}
		}
		return longArrayOf(total, packets)
	}

	/** /proc/net hex form of an IPv4 address, e.g. 10.66.0.2 -> 0200420A */
	@JvmStatic
	fun procHex(ipv4: String): String {
		val p = ipv4.split(".")
		val sb = StringBuilder()
		for (i in 3 downTo 0) {
			sb.append(String.format("%02X", Integer.parseInt(p[i])))
		}
		return sb.toString()
	}

	fun interface Condition {
		@Throws(Exception::class)
		fun met(): Boolean
	}

	@JvmStatic
	fun waitFor(what: String, timeoutMs: Long, c: Condition) {
		val end = SystemClock.elapsedRealtime() + timeoutMs
		var last: Exception? = null
		while (SystemClock.elapsedRealtime() < end) {
			try {
				if (c.met()) {
					return
				}
			} catch (e: Exception) {
				last = e
			}
			SystemClock.sleep(500)
		}
		throw AssertionError("Timed out waiting for " + what
			+ (if (last == null) "" else " (last error: $last)"))
	}
}
