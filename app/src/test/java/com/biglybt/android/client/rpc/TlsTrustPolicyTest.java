package com.biglybt.android.client.rpc;

import static com.biglybt.android.client.rpc.TlsTrustPolicy.Result.*;
import static org.junit.Assert.*;

import com.biglybt.android.client.rpc.TlsTrustPolicy.PinStore;

import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class TlsTrustPolicyTest
{
	private static final String FP_A = "AA:BB:CC";

	private static final String FP_B = "11:22:33";

	private Map<String, String> pins;

	private PinStore store;

	@Before
	public void setUp() {
		pins = new HashMap<>();
		store = new PinStore() {
			@Override
			public String get(String hostPort) {
				return pins.get(hostPort);
			}

			@Override
			public void put(String hostPort, String fingerprint) {
				pins.put(hostPort, fingerprint);
			}
		};
	}

	@Test
	public void caTrustedIsAcceptedWithoutPinning() {
		assertEquals(CA_TRUSTED, TlsTrustPolicy.decide(true, "h:443", FP_A, store));
		assertTrue(pins.isEmpty());
	}

	@Test
	public void caTrustedWinsOverExistingPin() {
		pins.put("h:443", FP_B);
		assertEquals(CA_TRUSTED, TlsTrustPolicy.decide(true, "h:443", FP_A, store));
	}

	@Test
	public void firstUsePinsAndAccepts() {
		TlsTrustPolicy.Result r = TlsTrustPolicy.decide(false, "h:9091", FP_A, store);
		assertEquals(PIN_STORED, r);
		assertTrue(TlsTrustPolicy.isAccepted(r));
		assertEquals(FP_A, pins.get("h:9091"));
	}

	@Test
	public void samePinnedCertIsAccepted() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store);
		assertEquals(PIN_MATCHED,
				TlsTrustPolicy.decide(false, "h:9091", FP_A.toLowerCase(), store));
	}

	@Test
	public void changedCertIsRejectedAndPinKept() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store);
		TlsTrustPolicy.Result r = TlsTrustPolicy.decide(false, "h:9091", FP_B, store);
		assertEquals(PIN_MISMATCH, r);
		assertFalse(TlsTrustPolicy.isAccepted(r));
		assertEquals(FP_A, pins.get("h:9091"));
	}

	@Test
	public void pinsArePerHostAndPort() {
		TlsTrustPolicy.decide(false, "h:9091", FP_A, store);
		assertEquals(PIN_STORED, TlsTrustPolicy.decide(false, "h:9092", FP_B, store));
		assertEquals(PIN_STORED, TlsTrustPolicy.decide(false, "other:9091", FP_B, store));
	}

	@Test
	public void missingFingerprintIsRejected() {
		assertEquals(PIN_MISMATCH, TlsTrustPolicy.decide(false, "h:1", null, store));
		assertEquals(PIN_MISMATCH, TlsTrustPolicy.decide(false, "h:1", "", store));
		assertTrue(pins.isEmpty());
	}

	@Test
	public void hostPortIsCaseInsensitive() {
		assertEquals("example.com:443", TlsTrustPolicy.hostPort("Example.COM", 443));
	}

	@Test
	public void fingerprintFormat() {
		assertEquals("00:0F:A0:FF", TlsTrustPolicy.formatFingerprint(new byte[] {
			0, 0x0f, (byte) 0xa0, (byte) 0xff
		}));
	}
}
