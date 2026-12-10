package com.biglybt.android.core.az

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbConfigValuesTest {

	@Test
	fun onlyShellAndRootMayCall() {
		assertTrue(AdbConfigValues.isAllowedCaller(2000))
		assertTrue(AdbConfigValues.isAllowedCaller(0))
		assertFalse(AdbConfigValues.isAllowedCaller(1000)) // system
		assertFalse(AdbConfigValues.isAllowedCaller(10182)) // an app
	}

	@Test
	fun parsesLongsAndBooleans() {
		assertEquals(2048L, AdbConfigValues.parse(25L, "2048"))
		assertEquals(2048L, AdbConfigValues.parse(25L, " 2048 "))
		assertEquals(1L, AdbConfigValues.parse(0L, "true"))
		assertEquals(0L, AdbConfigValues.parse(1L, "FALSE"))
		assertThrows(IllegalArgumentException::class.java) {
			AdbConfigValues.parse(25L, "2 MB")
		}
	}

	@Test
	fun parsesFloatsAndStrings() {
		assertEquals(1.5f, AdbConfigValues.parse(1.0f, "1.5"))
		assertEquals("tun0", AdbConfigValues.parse("".toByteArray(), "tun0"))
		assertEquals(" keep spaces ", AdbConfigValues.parse("x", " keep spaces "))
	}

	@Test
	fun refusesUnknownKeysListsAndMissingValues() {
		assertThrows(IllegalArgumentException::class.java) {
			AdbConfigValues.parse(null, "1")
		}
		assertThrows(IllegalArgumentException::class.java) {
			AdbConfigValues.parse(listOf("a"), "b")
		}
		assertThrows(IllegalArgumentException::class.java) {
			AdbConfigValues.parse(25L, null)
		}
	}

	@Test
	fun formatsStoredValues() {
		assertEquals("tun0", AdbConfigValues.format("tun0".toByteArray()))
		assertEquals("25", AdbConfigValues.format(25L))
		assertNull(AdbConfigValues.format(null))
		assertEquals("string", AdbConfigValues.typeOf("tun0".toByteArray()))
		assertEquals("long", AdbConfigValues.typeOf(25L))
	}
}
