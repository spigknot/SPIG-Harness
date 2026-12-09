package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.Map;
import org.junit.Test;

/**
 * Refusal counters are keyed by status, reason and branch so 400 (parse) vs
 * 403 (origin/Host) vs 431 (size) and short vs long vs handoff 503s never
 * collapse into one bucket. Keys outside the closed allowlist are dropped.
 * Static state is shared, so every assertion uses before/after deltas.
 */
public final class LanRefusalCountersTest {
  private static long get(String key) {
    Long value = LanRefusalCounters.snapshot().get(key);
    return value == null ? 0 : value;
  }

  @Test
  public void countsAccumulatePerStatusReasonAndBranch() {
    long streamBefore = get("503_PROXY_BUSY_stream");
    long handoffBefore = get("503_PROXY_BUSY_handoff");
    LanRefusalCounters.count(503, "PROXY_BUSY", "stream");
    LanRefusalCounters.count(503, "PROXY_BUSY", "stream");
    LanRefusalCounters.count(503, "PROXY_BUSY", "handoff");
    assertEquals(streamBefore + 2, get("503_PROXY_BUSY_stream"));
    assertEquals(handoffBefore + 1, get("503_PROXY_BUSY_handoff"));
  }

  @Test
  public void closedAllowlistDropsAnythingElse() {
    long streamBefore = get("503_PROXY_BUSY_stream");
    LanRefusalCounters.count(200, "PROXY_BUSY", "stream");
    LanRefusalCounters.count(99, "PROXY_BUSY", "stream");
    LanRefusalCounters.count(503, "NOT_A_REASON", "stream");
    LanRefusalCounters.count(503, null, "stream");
    LanRefusalCounters.count(503, "PROXY_BUSY", "elsewhere");
    LanRefusalCounters.count(503, "PROXY_BUSY", null);
    LanRefusalCounters.count(503, "PROXY_BUSY", "http://x/");
    LanRefusalCounters.count(503, "PROXY_BUSY", "192.168.1.2");
    assertEquals(streamBefore, get("503_PROXY_BUSY_stream"));
    assertNull(LanRefusalCounters.snapshot().get("503_NOT_A_REASON_stream"));
  }

  @Test
  public void malformedFamiliesStaySeparate() {
    long e400 = get("400_BAD_REQUEST_refusal");
    long e403 = get("403_BAD_REQUEST_refusal");
    long e431 = get("431_BAD_REQUEST_refusal");
    LanRefusalCounters.count(400, "BAD_REQUEST", "refusal");
    LanRefusalCounters.count(403, "BAD_REQUEST", "refusal");
    LanRefusalCounters.count(431, "BAD_REQUEST", "refusal");
    Map<String, Long> snapshot = LanRefusalCounters.snapshot();
    assertEquals(Long.valueOf(e400 + 1), snapshot.get("400_BAD_REQUEST_refusal"));
    assertEquals(Long.valueOf(e403 + 1), snapshot.get("403_BAD_REQUEST_refusal"));
    assertEquals(Long.valueOf(e431 + 1), snapshot.get("431_BAD_REQUEST_refusal"));
  }
}
