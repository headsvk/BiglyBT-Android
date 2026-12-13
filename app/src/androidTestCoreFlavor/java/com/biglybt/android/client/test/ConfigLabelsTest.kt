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

package com.biglybt.android.client.test

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * Full Settings shows the core's config sections as config-get returns them.
 * A label the Android core's message bundle doesn't have comes back as the
 * raw key, "!ConfigView...!" (the Android bundle is a hand-picked subset of
 * the core's, core/uis/src/com/biglybt/ui/android/internat). Walks every
 * section at the Advanced user mode and fails on any raw key.
 */
@RunWith(AndroidJUnit4::class)
class ConfigLabelsTest {

	private var sessionId = ""

	@Test
	fun everySettingHasALabel() {
		CoreTestUtils.startCoreService()
		CoreTestUtils.waitForCoreUp(Process.myUid())

		val raw = sortedMapOf<String, MutableSet<String>>()
		val seen = HashSet<String>()
		val todo = ArrayDeque(listOf("root"))
		while (todo.isNotEmpty()) {
			val id = todo.removeFirst()
			if (!seen.add(id)) {
				continue
			}
			val args = JSONObject().put("sections", JSONArray().put(id))
				.put("max-user-mode", 2)
			val section = rpc("config-get", args).getJSONObject("arguments")
				.getJSONObject("sections").getJSONObject(id)
			val subs = section.optJSONArray("sub-sections")
			section.remove("sub-sections")
			collectRawKeys(section, id, raw)
			for (i in 0 until (subs?.length() ?: 0)) {
				val sub = subs!!.getJSONObject(i)
				collectRawKeys(sub.opt("name"), id, raw)
				sub.optString("id").takeIf { it.isNotEmpty() }?.let { todo.add(it) }
			}
		}
		assertTrue("only $seen sections", seen.size > 10)
		assertTrue("Settings show raw message keys (add them to the Android "
			+ "MessagesBundle):\n" + raw.entries.joinToString("\n") {
				"${it.key}  (${it.value.joinToString()})"
			}, raw.isEmpty())
	}

	private fun collectRawKeys(o: Any?, where: String,
		out: MutableMap<String, MutableSet<String>>) {
		when (o) {
			is JSONObject -> o.keys().forEach { collectRawKeys(o.get(it), where, out) }
			is JSONArray -> for (i in 0 until o.length()) collectRawKeys(o.get(i), where, out)
			// Only message keys: a few upstream sections pass literal text (the
			// "Net Test" plugin's labels, the security section's public key),
			// which shows the same way on desktop
			is String -> RAW_KEY.matchEntire(o)?.takeIf { '.' in it.groupValues[1] }?.let {
				out.getOrPut(it.groupValues[1]) { sortedSetOf() }.add(where)
			}
		}
	}

	/** The local core's RPC; it lets 127.0.0.1 in without a password. */
	private fun rpc(method: String, args: JSONObject): JSONObject {
		val body = JSONObject().put("method", method).put("arguments", args)
			.toString().toByteArray()
		repeat(2) {
			val con = URL("http://127.0.0.1:9093/transmission/rpc")
				.openConnection() as HttpURLConnection
			try {
				con.connectTimeout = 10_000
				con.readTimeout = 60_000
				con.doOutput = true
				con.setRequestProperty("Content-Type", "application/json")
				con.setRequestProperty("X-Transmission-Session-Id", sessionId)
				con.outputStream.use { it.write(body) }
				if (con.responseCode == 409) {
					sessionId = con.getHeaderField("X-Transmission-Session-Id") ?: ""
					return@repeat
				}
				return JSONObject(con.inputStream.bufferedReader().readText())
			} finally {
				con.disconnect()
			}
		}
		throw AssertionError("$method: no session id")
	}

	private companion object {
		val RAW_KEY = Regex("!(.+)!")
	}
}
