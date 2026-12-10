package com.biglybt.android.client.rpc

import com.biglybt.android.client.rpc.TlsTrustPolicy.PinStore
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result.CA_TRUSTED
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result.PIN_MATCHED
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result.PIN_MISMATCH
import com.biglybt.android.client.rpc.TlsTrustPolicy.Result.PIN_STORED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TlsTrustPolicyTest {
	private lateinit var pins: MutableMap<String, String>

	private lateinit var store: PinStore

	@Before
	fun setUp() {
		pins = HashMap()
		store = object : PinStore {
			override fun get(hostPort: String): String? {
				return pins[hostPort]
			}

			override fun put(hostPort: String, fingerprint: String) {
				pins[hostPort] = fingerprint
			}
		}
	}

	@Test
	fun caTrustedIsAcceptedWithoutPinning() {
		assertEquals(CA_TRUSTED, TlsTrustPolicy.decide(true, "h:443", FP_A, store))
		assertTrue(pins.isEmpty())
	}

	@Test
	fun caTrustedWinsOverExistingPin() {
		pins["h:443"] = FP_B
		assertEquals(CA_TRUSTED, TlsTrustPolicy.decide(true, "h:443", FP_A, store))
	}

	@Test
	fun firstUsePinsAndAccepts() {
		val r = TlsTrustPolicy.decide(false, "h:9091", FP_A, store)
		assertEquals(PIN_STORED, r)
		assertTrue(TlsTrustPolicy.isAccepted(r))
		assertEquals(FP_A, pins["h:9091"])
	}

	@Test
	fun samePinnedCertIsAccepted() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store)
		assertEquals(PIN_MATCHED,
			TlsTrustPolicy.decide(false, "h:9091", FP_A.lowercase(), store))
	}

	@Test
	fun changedCertIsRejectedAndPinKept() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store)
		val r = TlsTrustPolicy.decide(false, "h:9091", FP_B, store)
		assertEquals(PIN_MISMATCH, r)
		assertFalse(TlsTrustPolicy.isAccepted(r))
		assertEquals(FP_A, pins["h:9091"])
	}

	@Test
	fun pinsArePerHostAndPort() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store)
		assertEquals(PIN_STORED, TlsTrustPolicy.decide(false, "h:9092", FP_B, store))
		assertEquals(PIN_STORED, TlsTrustPolicy.decide(false, "other:9091", FP_B, store))
	}

	@Test
	fun missingFingerprintIsRejected() {
		assertEquals(PIN_MISMATCH, TlsTrustPolicy.decide(false, "h:1", null, store))
		assertEquals(PIN_MISMATCH, TlsTrustPolicy.decide(false, "h:1", "", store))
		assertTrue(pins.isEmpty())
	}

	@Test
	fun hostPortIsCaseInsensitive() {
		assertEquals("example.com:443", TlsTrustPolicy.hostPort("Example.COM", 443))
	}

	@Test
	fun fingerprintFormat() {
		assertEquals("00:0F:A0:FF", TlsTrustPolicy.formatFingerprint(byteArrayOf(
			0, 0x0f, 0xa0.toByte(), 0xff.toByte()
		)))
	}

	companion object {
		private const val FP_A = "AA:BB:CC"

		private const val FP_B = "11:22:33"
	}
}
