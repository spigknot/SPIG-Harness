package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;

/**
 * Defensive synthetic test: a different VPN may reuse the same interface name
 * and the same local IP. Cached suggestions are bound to the Network identity
 * (equality token), so a swap invalidates them even when ifName+IP collide; a
 * late result for the old network never reappears. No real VPN involved.
 */
public final class LanTailnetSuggesterNetTest {
  private final Object netA = new Object();
  private final Object netB = new Object();

  @Before
  public void reset() {
    LanTailnetSuggester.resetForTests();
  }

  @Test
  public void sameIfNameAndIpOnAnotherNetworkDoesNotHit() {
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0",
            "100.114.88.45",
            List.of("oneplus15.tailnet.ts.net", "oneplus15"),
            1_000_000L,
            Set.of("100.114.88.45"),
            netA));
    // Same pair, other network: miss.
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", netB, 1_000_000L).isEmpty());
    // Same network still hits.
    assertEquals(
        List.of("oneplus15.tailnet.ts.net", "oneplus15"),
        LanTailnetSuggester.peek("tun0", "100.114.88.45", netA, 1_000_000L));
  }

  @Test
  public void lateResultForOldNetworkIsDroppedAfterSwap() {
    List<String> oldNames = List.of("old.tailnet.ts.net", "old");
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", oldNames, 1_000_000L, Set.of("100.114.88.45"), netA));
    // Swap to another network reusing ifName+IP: the entry is gone and the
    // delayed old-network result must not come back.
    List<String> freshNames = List.of("new.tailnet.ts.net", "new");
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", freshNames, 2_000_000L, Set.of("100.114.88.45"), netB));
    assertEquals(freshNames, LanTailnetSuggester.peek("tun0", "100.114.88.45", netB, 2_000_000L));
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", netA, 2_000_000L).isEmpty());
  }

  @Test
  public void nullNetworkNeverValidates() {
    assertFalse(
        LanTailnetSuggester.adopt(
            "tun0",
            "100.114.88.45",
            List.of("oneplus15"),
            1_000_000L,
            Set.of("100.114.88.45"),
            null));
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", null, 1_000_000L).isEmpty());
    assertTrue(
        LanTailnetSuggester.peek("tun0", "100.114.88.45", new Object(), 1_000_000L).isEmpty());
  }
}
