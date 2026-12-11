package com.biglybt.android.client.test

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.biglybt.android.client.BiglyBTApp
import com.biglybt.android.client.activity.TorrentViewActivity
import com.biglybt.android.client.rpc.ReplyMapReceivedListener
import com.biglybt.android.client.rpc.TorrentAddedReceivedListener
import com.biglybt.android.client.rpc.TransmissionRPC
import com.biglybt.android.client.session.RemoteProfile
import com.biglybt.android.client.session.RemoteProfileFactory
import com.biglybt.android.client.session.SessionManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The remote-only app ("BiglyBT Remote") controls a real BiglyBT core: the
 * full app's, running on the same device (started by the full app's
 * RemoteHostCore, see scripts/ci/emulator-tests.sh). Goes through the app's
 * own path: a saved remote profile, TorrentViewActivity, the Session and its
 * TransmissionRPC client. The core lets 127.0.0.1 in without a password.
 */
@RunWith(AndroidJUnit4::class)
class RemoteClientTest {
	private var profileID: String? = null

	@After
	fun tearDown() {
		profileID?.let { id ->
			SessionManager.removeSession(id, true)
			BiglyBTApp.getAppPreferences().removeRemoteProfile(id)
		}
	}

	@Test
	fun addListRemoveTorrentOnRemoteCore() {
		waitForPort(HOST, PORT, 180_000)

		val profile = RemoteProfileFactory.create(RemoteProfile.TYPE_NORMAL)
		profile.setNick("Emulator core")
		profile.setHost(HOST)
		profile.setPort(PORT)
		BiglyBTApp.getAppPreferences().addRemoteProfile(profile)
		val id = profile.getID()
		profileID = id

		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val intent = Intent(ctx, TorrentViewActivity::class.java)
			.setAction(Intent.ACTION_VIEW)
			.putExtra(SessionManager.BUNDLE_KEY, id)
		ActivityScenario.launch<TorrentViewActivity>(intent).use {
			val rpc = sessionRpc(id)

			// The test core may still have the torrent from an earlier run
			torrentIdForHash(rpc, HASH)?.let { removeTorrent(rpc, it) }

			val added = addTorrent(rpc, MAGNET)
			val torrentId = (added["id"] as Number).toLong()
			assertEquals("hash of the added torrent", HASH,
				(added["hashString"] as String).uppercase())

			assertEquals("torrent-get lists the added torrent", torrentId,
				torrentIdForHash(rpc, HASH))

			// The core removes it in the background: torrent-remove answers first
			removeTorrent(rpc, torrentId)
			val end = SystemClock.elapsedRealtime() + 30_000
			while (torrentIdForHash(rpc, HASH) != null) {
				assertFalse("torrent still listed 30 s after torrent-remove",
					SystemClock.elapsedRealtime() > end)
				SystemClock.sleep(500)
			}
		}
	}

	/** The session's RPC client, once the session has connected. */
	private fun sessionRpc(id: String): TransmissionRPC {
		val session = SessionManager.getSession(id, null)
		assertNotNull("session for the profile", session)
		val rpc = AtomicReference<TransmissionRPC>()
		val ready = CountDownLatch(1)
		session.addSessionListener { r ->
			rpc.set(r)
			ready.countDown()
		}
		assertTrue("session connected to the core within 60 s",
			ready.await(60, TimeUnit.SECONDS))
		return rpc.get()
	}

	private fun addTorrent(rpc: TransmissionRPC, url: String): Map<*, *> {
		val result = AtomicReference<Map<*, *>>()
		val error = AtomicReference<String>()
		val done = CountDownLatch(1)
		// Paused: the test only needs the core to have it, not to download
		rpc.addTorrentByUrl(url, "Big Buck Bunny", true,
			object : TorrentAddedReceivedListener {
				override fun torrentAdded(mapTorrentAdded: Map<*, *>, duplicate: Boolean) {
					result.set(mapTorrentAdded)
					done.countDown()
				}

				override fun torrentAddFailed(message: String) {
					error.set("failed: $message")
					done.countDown()
				}

				override fun torrentAddError(e: Throwable) {
					error.set("error: $e")
					done.countDown()
				}
			})
		assertTrue("torrent-add answered", done.await(30, TimeUnit.SECONDS))
		error.get()?.let { fail("torrent-add $it") }
		return result.get()
	}

	private fun torrentIdForHash(rpc: TransmissionRPC, hash: String): Long? {
		val fields = mapOf("fields" to listOf("id", "hashString"))
		val args = call("torrent-get") { l -> rpc.simpleRpcCall("torrent-get", fields, l) }
		val torrents = args["torrents"] as List<*>
		return torrents.map { it as Map<*, *> }
			.firstOrNull { (it["hashString"] as String).equals(hash, ignoreCase = true) }
			?.let { (it["id"] as Number).toLong() }
	}

	private fun removeTorrent(rpc: TransmissionRPC, torrentId: Long) {
		call("torrent-remove") { l -> rpc.removeTorrent(longArrayOf(torrentId), true, l) }
	}

	/** Runs one RPC call and returns its "arguments" map. */
	private fun call(method: String, send: (ReplyMapReceivedListener) -> Unit): Map<*, *> {
		val reply = AtomicReference<Map<*, *>>()
		val error = AtomicReference<String>()
		val done = CountDownLatch(1)
		val listener = object : ReplyMapReceivedListener {
			override fun rpcSuccess(requestID: String?, optionalMap: Map<*, *>?) {
				reply.set(optionalMap ?: emptyMap<Any, Any>())
				done.countDown()
			}

			override fun rpcError(requestID: String?, e: Throwable?) {
				error.set("error: $e")
				done.countDown()
			}

			override fun rpcFailure(requestID: String?, message: String?) {
				error.set("failure: $message")
				done.countDown()
			}
		}
		send(listener)
		assertTrue("$method answered", done.await(30, TimeUnit.SECONDS))
		error.get()?.let { fail("$method $it") }
		return reply.get()
	}

	private fun waitForPort(host: String, port: Int, timeoutMs: Long) {
		val end = SystemClock.elapsedRealtime() + timeoutMs
		while (true) {
			try {
				Socket().use { it.connect(InetSocketAddress(host, port), 1_000) }
				return
			} catch (e: Exception) {
				assertFalse("BiglyBT core listening on $host:$port within "
					+ timeoutMs / 1000 + " s (is the full app's core running?)",
					SystemClock.elapsedRealtime() > end)
				SystemClock.sleep(1_000)
			}
		}
	}

	companion object {
		private const val HOST = "127.0.0.1"
		private const val PORT = 9093

		/** Big Buck Bunny (Blender Foundation, CC BY), a common test torrent */
		private const val HASH = "DD8255ECDC7CA55FB0BBF81323D87062DB1F6D1C"
		private const val MAGNET =
			"magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny"
	}
}
