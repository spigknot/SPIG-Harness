package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Before;
import org.junit.Test;

public final class LanLogDedupeTest {
  @Before
  public void reset() {
    LanLogDedupe.resetForTests();
  }

  @Test
  public void firstOccurrencePassesAndRepeatWithinWindowDrops() {
    assertTrue(LanLogDedupe.shouldLog("k", 1_000L, 60_000L));
    assertFalse(LanLogDedupe.shouldLog("k", 1_001L, 60_000L));
    assertFalse(LanLogDedupe.shouldLog("k", 60_999L, 60_000L));
  }

  @Test
  public void windowExpiryAndDistinctKeysPass() {
    assertTrue(LanLogDedupe.shouldLog("k", 1_000L, 60_000L));
    assertTrue(LanLogDedupe.shouldLog("k", 61_000L, 60_000L));
    assertTrue(LanLogDedupe.shouldLog("other", 61_000L, 60_000L));
  }
}
