package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

/**
 * User-facing LAN remember contract. The Config UI promises "90 days without
 * a password, revocable anytime" with a 12h session cookie, so these numbers
 * and the restart/revoke journey are pinned here: changing any of them
 * without updating the UI copy and docs breaks this test on purpose.
 */
public final class LanRememberContractTest {
  private static final String UI_SESSION_HOURS = "43200";
  private static final String UI_PAIR_DAYS = "7776000";
  private static final long NOW = 1_700_000_000_000L;

  @Test
  public void rememberedSessionCookieIsTwelveHours() {
    assertEquals(UI_SESSION_HOURS, LanCookieHeader.REMEMBER_MAX_AGE);
  }

  @Test
  public void pairCookieAgeMatchesNinetyDayPairingLifetime() {
    assertEquals(UI_PAIR_DAYS, LanDevicePairing.PAIR_COOKIE_MAX_AGE);
    assertEquals(
        Long.parseLong(LanDevicePairing.PAIR_COOKIE_MAX_AGE) * 1000L,
        LanDevicePairing.PAIRING_TTL_MS);
    assertEquals(90L * 24 * 3600 * 1000, LanDevicePairing.PAIRING_TTL_MS);
  }

  @Test
  public void sharedPortNumberMatchesLocalBackendPort() {
    assertEquals(Constants.DSH_WEB_PORT, LanPortPolicy.SHARED_PORT);
    assertEquals(3080, LanPortPolicy.SHARED_PORT);
  }

  @Test
  public void pairCookieCarriesSingleDottedCredentialWithPairAge() {
    LanDevicePairing.Created created = LanDevicePairing.create(new SecureRandom(), NOW);
    String header = LanCookieHeader.pair("dsha_pair", created.presented);
    assertTrue(header.startsWith("dsha_pair=" + created.presented + ";"));
    assertTrue(header.contains("Max-Age=" + UI_PAIR_DAYS));
    assertTrue(header.contains("HttpOnly"));
    assertTrue(header.contains("SameSite=Strict"));
    // A malformed presented value must not become a cookie at all.
    assertEquals("", LanCookieHeader.pair("dsha_pair", "nodot"));
    assertEquals("", LanCookieHeader.pair("dsha_pair", "a.b.c"));
    assertEquals("", LanCookieHeader.pair("dsha_pair", null));
  }

  @Test
  public void pairingSurvivesRestartAndDiesOnRevocation() {
    // Password login with the opt-in on: the device is paired.
    LanDevicePairing.Created created = LanDevicePairing.create(new SecureRandom(), NOW);
    Map<String, LanDevicePairing.Device> store = new LinkedHashMap<>();
    store.put(created.device.id, created.device);
    assertTrue(LanDevicePairing.verify(store, created.presented, NOW));

    // Simulated restart: the store is reloaded from private persistence,
    // the session token is new, but the pair still verifies.
    Map<String, LanDevicePairing.Device> reloaded =
        LanDevicePairing.parse(LanDevicePairing.serialize(store));
    assertEquals(1, reloaded.size());
    assertTrue(LanDevicePairing.verify(reloaded, created.presented, NOW + 1000L));

    // Password change / opt-out revokes every remembered device at once.
    reloaded.clear();
    assertTrue(reloaded.isEmpty());
    assertFalse(LanDevicePairing.verify(reloaded, created.presented, NOW + 2000L));

    // A fresh password login re-pairs the device with a new secret.
    LanDevicePairing.Created relogin = LanDevicePairing.create(new SecureRandom(), NOW + 3000L);
    reloaded.put(relogin.device.id, relogin.device);
    assertTrue(LanDevicePairing.verify(reloaded, relogin.presented, NOW + 3000L));
    assertFalse(relogin.presented.equals(created.presented));
  }

  @Test
  public void expiredPairingNeverMintsASession() {
    LanDevicePairing.Created created = LanDevicePairing.create(new SecureRandom(), NOW);
    Map<String, LanDevicePairing.Device> store = new LinkedHashMap<>();
    store.put(created.device.id, created.device);
    assertTrue(LanDevicePairing.verify(store, created.presented, NOW));
    assertFalse(
        LanDevicePairing.verify(store, created.presented, NOW + LanDevicePairing.PAIRING_TTL_MS));
  }
}
