package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Before;
import org.junit.Test;

/**
 * Debug-only refusal logging: first event per key emits immediately with an
 * exact, data-free line; repeats inside the window are accumulated, never
 * spammed; the window expiry reports the suppressed count.
 */
public final class LanRefusalThrottleTest {
  @Before
  public void reset() {
    LanRefusalThrottle.resetForTests();
  }

  @Test
  public void firstEventEmitsImmediatelyWithExactLine() {
    String line = LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "stream", 1_000_000L);
    assertEquals(
        "status=503 reason=PROXY_BUSY branch=stream total=1 suppressed=0", line);
  }

  @Test
  public void repeatsInsideWindowAreAccumulatedNotEmitted() {
    assertNotNull(LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "stream", 2_000_000L));
    assertNull(LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "stream", 2_001_000L));
    assertNull(LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "stream", 2_002_000L));
    String summary =
        LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "stream", 2_000_000L + 5_000L);
    assertEquals(
        "status=503 reason=PROXY_BUSY branch=stream total=4 suppressed=2", summary);
  }

  @Test
  public void keysAreIndependentAndClosed() {
    assertNotNull(LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "handoff", 3_000_000L));
    assertNotNull(LanRefusalThrottle.evaluate(403, "BAD_REQUEST", "refusal", 3_000_000L));
    assertNull(LanRefusalThrottle.evaluate(503, "nope", "stream", 3_000_000L));
    assertNull(LanRefusalThrottle.evaluate(503, "PROXY_BUSY", "nope", 3_000_000L));
    assertNull(LanRefusalThrottle.evaluate(200, "PROXY_BUSY", "stream", 3_000_000L));
  }

  @Test
  public void linesCarryNoRequestData() {
    // The exact format is pinned: status/reason/branch/counts only, so URLs,
    // hosts, cookies, tokens, bodies and IPs can never appear in a line.
    assertEquals(
        "status=400 reason=BAD_REQUEST branch=refusal total=1 suppressed=0",
        LanRefusalThrottle.evaluate(400, "BAD_REQUEST", "refusal", 4_000_000L));
  }
}
