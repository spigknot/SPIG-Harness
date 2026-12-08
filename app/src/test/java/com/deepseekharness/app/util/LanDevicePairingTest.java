package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

public final class LanDevicePairingTest {
  private static final long NOW = 1_700_000_000_000L;

  private static Map<String, LanDevicePairing.Device> store(LanDevicePairing.Created created) {
    Map<String, LanDevicePairing.Device> store = new LinkedHashMap<>();
    store.put(created.device.id, created.device);
    return store;
  }

  @Test
  public void createdPairingVerifiesAndWrongSecretDoesNot() {
    LanDevicePairing.Created created =
        LanDevicePairing.create(new SecureRandom(), NOW);
    assertTrue(created.presented.indexOf('.') > 0);
    assertEquals(created.presented.lastIndexOf('.'), created.presented.indexOf('.'));
    assertTrue(LanDevicePairing.verify(store(created), created.presented, NOW));
    String tampered =
        created.presented.substring(0, created.presented.indexOf('.') + 1) + "A".repeat(43);
    assertFalse(LanDevicePairing.verify(store(created), tampered, NOW));
    assertFalse(LanDevicePairing.verify(store(created), "unknown." + "A".repeat(43), NOW));
  }

  @Test
  public void malformedPresentationsFailClosed() {
    LanDevicePairing.Created created =
        LanDevicePairing.create(new SecureRandom(), NOW);
    Map<String, LanDevicePairing.Device> store = store(created);
    for (String bad :
        new String[] {null, "", "nodot", ".", "a.b.c", ".secret", "id."}) {
      assertFalse(bad, LanDevicePairing.verify(store, bad, NOW));
    }
    assertFalse(LanDevicePairing.verify(null, created.presented, NOW));
    assertFalse(LanDevicePairing.verify(new LinkedHashMap<>(), created.presented, NOW));
  }

  @Test
  public void expiredAndFutureDatedPairingsDoNotVerify() {
    LanDevicePairing.Created created =
        LanDevicePairing.create(new SecureRandom(), NOW);
    Map<String, LanDevicePairing.Device> store = store(created);
    assertTrue(
        LanDevicePairing.verify(store, created.presented, NOW + LanDevicePairing.PAIRING_TTL_MS - 1));
    assertFalse(
        LanDevicePairing.verify(store, created.presented, NOW + LanDevicePairing.PAIRING_TTL_MS));
    assertFalse(LanDevicePairing.verify(store, created.presented, NOW - 1));
  }

  @Test
  public void tamperedStoreHashNeverVerifies() {
    LanDevicePairing.Created created =
        LanDevicePairing.create(new SecureRandom(), NOW);
    Map<String, LanDevicePairing.Device> store = store(created);
    store.put(
        created.device.id,
        new LanDevicePairing.Device(
            created.device.id,
            created.device.saltB64,
            Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]),
            created.device.createdAt,
            created.device.expiresAt));
    assertFalse(LanDevicePairing.verify(store, created.presented, NOW));
  }

  @Test
  public void pruneDropsExpiredAndCapsOldestFirst() {
    Map<String, LanDevicePairing.Device> store = new LinkedHashMap<>();
    java.util.List<String> ids = new java.util.ArrayList<>();
    for (int i = 0; i < LanDevicePairing.MAX_DEVICES + 2; i++) {
      LanDevicePairing.Created created =
          LanDevicePairing.create(new SecureRandom(), NOW + i * 1000L);
      store.put(created.device.id, created.device);
      ids.add(created.device.id);
    }
    Map<String, LanDevicePairing.Device> pruned = LanDevicePairing.prune(store, NOW + 5000L);
    assertEquals(LanDevicePairing.MAX_DEVICES, pruned.size());
    assertFalse(pruned.containsKey(ids.get(0)));
    assertFalse(pruned.containsKey(ids.get(1)));
    assertTrue(pruned.containsKey(ids.get(ids.size() - 1)));
  }

  @Test
  public void serializationRoundTripsAndSkipsBadLines() {
    LanDevicePairing.Created first = LanDevicePairing.create(new SecureRandom(), NOW);
    LanDevicePairing.Created second = LanDevicePairing.create(new SecureRandom(), NOW + 1);
    Map<String, LanDevicePairing.Device> store = new LinkedHashMap<>();
    store.put(first.device.id, first.device);
    store.put(second.device.id, second.device);
    String raw =
        LanDevicePairing.serialize(store)
            + "\nbroken-line\n"
            + "id:only:three\n"
            + "x:e30=:e30=:notanumber:123\n"
            + "y:e30=:!!!:1:2\n";
    Map<String, LanDevicePairing.Device> parsed = LanDevicePairing.parse(raw);
    assertEquals(2, parsed.size());
    assertTrue(LanDevicePairing.verify(parsed, first.presented, NOW));
    assertTrue(LanDevicePairing.verify(parsed, second.presented, NOW + 1));
    assertEquals("", LanDevicePairing.serialize(null));
    assertTrue(LanDevicePairing.parse(null).isEmpty());
    assertTrue(LanDevicePairing.parse("").isEmpty());
  }

  @Test
  public void secretsAreRandomPerDevice() {
    LanDevicePairing.Created a = LanDevicePairing.create(new SecureRandom(), NOW);
    LanDevicePairing.Created b = LanDevicePairing.create(new SecureRandom(), NOW);
    assertFalse(a.presented.equals(b.presented));
    assertFalse(a.device.hashB64.equals(b.device.hashB64));
  }
}
