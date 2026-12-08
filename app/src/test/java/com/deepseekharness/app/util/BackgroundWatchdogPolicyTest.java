package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Watchdog limitado com backoff: desligado por padrão, sem competir com upstream.
 *
 * <p>Quando desligado, o chamador usa o caminho legado. Quando ligado, o restart continua passando
 * por {@code canAutoRestart()}/{@code restartWebAutomatically()}, apenas com orçamento estreito.
 */
public class BackgroundWatchdogPolicyTest {

  @Test
  public void backoffDoublesAndSaturates() {
    assertEquals(30_000L, BackgroundWatchdogPolicy.delayForAttempt(1));
    assertEquals(60_000L, BackgroundWatchdogPolicy.delayForAttempt(2));
    assertEquals(120_000L, BackgroundWatchdogPolicy.delayForAttempt(3));
    assertEquals(240_000L, BackgroundWatchdogPolicy.delayForAttempt(4));
    assertEquals(480_000L, BackgroundWatchdogPolicy.delayForAttempt(5));
    assertEquals(480_000L, BackgroundWatchdogPolicy.delayForAttempt(6));
    assertEquals(480_000L, BackgroundWatchdogPolicy.delayForAttempt(100));
  }

  @Test
  public void invalidAttemptFallsBackToBase() {
    assertEquals(30_000L, BackgroundWatchdogPolicy.delayForAttempt(0));
    assertEquals(30_000L, BackgroundWatchdogPolicy.delayForAttempt(-3));
  }

  @Test
  public void disabledNeverRestarts() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            false, 3, 0, 100_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void needsThreeConsecutiveProbeFails() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 0, 0, 100_000L, 0L, false, false, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 2, 0, 100_000L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void backoffWindowBlocksEarlyRetry() {
    // attempts=0 → próxima é a 1ª (30s). last=0, now=29.999 → ainda não.
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 29_999L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 30_000L, 0L, false, false, false, true, true));
    // attempts=1 → próxima é a 2ª (60s).
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 1, 59_999L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 1, 60_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void blockedBudgetNeverRestarts() {
    for (int attempts = BackgroundWatchdogPolicy.MAX_RESTARTS;
        attempts <= BackgroundWatchdogPolicy.MAX_RESTARTS + 2;
        attempts++) {
      assertTrue(BackgroundWatchdogPolicy.isBlockedLocally(attempts));
      assertFalse(
          BackgroundWatchdogPolicy.shouldRestart(
              true, 3, attempts, 10_000_000L, 0L, false, false, false, true, true));
    }
    assertFalse(BackgroundWatchdogPolicy.isBlockedLocally(0));
    assertFalse(
        BackgroundWatchdogPolicy.isBlockedLocally(BackgroundWatchdogPolicy.MAX_RESTARTS - 1));
  }

  @Test
  public void manualStopStaleAndNonCandidateNeverRestart() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, true, false, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, false, true, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, false, false, true, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, false, false, false, false, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 100_000L, 0L, false, false, false, true, false));
  }
}
