package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

/** Refusal counters are keyed by reason and never leak request details. */
public final class LanRefusalCountersTest {
  @Test
  public void countsAccumulatePerReason() {
    String proxy = "UNIT_PROXY_BUSY_" + System.nanoTime();
    String bad = "UNIT_BAD_REQUEST_" + System.nanoTime();
    assertNull(LanRefusalCounters.snapshot().get(proxy));
    LanRefusalCounters.count(proxy);
    LanRefusalCounters.count(proxy);
    LanRefusalCounters.count(bad);
    assertEquals(Long.valueOf(2), LanRefusalCounters.snapshot().get(proxy));
    assertEquals(Long.valueOf(1), LanRefusalCounters.snapshot().get(bad));
  }

  @Test
  public void nullReasonsAreIgnored() {
    int size = LanRefusalCounters.snapshot().size();
    LanRefusalCounters.count(null);
    assertEquals(size, LanRefusalCounters.snapshot().size());
  }
}
