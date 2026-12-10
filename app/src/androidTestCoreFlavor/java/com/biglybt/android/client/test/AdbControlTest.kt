package com.biglybt.android.client.test

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The adb control channel (AdbControlProvider), called the way a developer
 * calls it: "adb shell content call", as the shell user.
 */
@RunWith(AndroidJUnit4::class)
class AdbControlTest {

	private var adbControlWas = false

	@Before
	fun setUp() {
		adbControlWas = CoreTestUtils.setAdbControl(false)
	}

	@After
	fun tearDown() {
		CoreTestUtils.setAdbControl(adbControlWas)
	}

	@Test
	fun refusedWhileOff() {
		val out = CoreTestUtils.shellScript("content call --uri content://"
			+ CoreTestUtils.APP_PKG + ".adbcontrol --method get --arg 'Bind IP'")
		assertTrue(out, out.contains("ok=false") && out.contains("ADB control is off"))
	}

	@Test
	fun setGetAndRestore() {
		CoreTestUtils.setAdbControl(true)
		CoreTestUtils.startCoreService()
		CoreTestUtils.waitForCoreUp(Process.myUid())

		val key = "Max Upload Speed KBs"
		val was = CoreTestUtils.adbConfigGet(key)
		try {
			CoreTestUtils.adbConfigSet(key, "2048")
			assertEquals("2048", CoreTestUtils.adbConfigGet(key))

			val bad = CoreTestUtils.shellScript("content call --uri content://"
				+ CoreTestUtils.APP_PKG + ".adbcontrol --method set --arg '" + key
				+ "' --extra 'value:s:2 MB'")
			assertTrue(bad, bad.contains("ok=false"))
			assertEquals("2048", CoreTestUtils.adbConfigGet(key))
		} finally {
			CoreTestUtils.adbConfigSet(key, was)
		}
		assertEquals(was, CoreTestUtils.adbConfigGet(key))
	}
}
