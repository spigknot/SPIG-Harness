package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Watchdog limitado com backoff: desligado por padrão e, quando desligado, sem nenhuma recuperação
 * automática. Orçamento por geração, reset só após 120s estáveis.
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
  public void bootRetryIsReadyOnFreshEpisode() {
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.READY,
        BackgroundWatchdogPolicy.bootRetry(0, -1, 0, 60_000L, 0L));
    // Primeira tentativa não espera backoff: uptime pós-reboot é pequeno.
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.READY,
        BackgroundWatchdogPolicy.bootRetry(0, -1, 0, 5_000L, 0L));
  }

  @Test
  public void bootRetryWaitsForBackoffWindow() {
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.WAIT,
        BackgroundWatchdogPolicy.bootRetry(1, 0, 0, 100_000L + 59_999L, 100_000L));
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.READY,
        BackgroundWatchdogPolicy.bootRetry(1, 0, 0, 100_000L + 60_000L, 100_000L));
  }

  @Test
  public void bootRetryExhaustsAfterFiveAttempts() {
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.EXHAUSTED,
        BackgroundWatchdogPolicy.bootRetry(5, 0, 0, 10_000_000L, 9_000_000L));
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.EXHAUSTED,
        BackgroundWatchdogPolicy.bootRetry(9, 0, 0, 10_000_000L, 9_000_000L));
  }

  @Test
  public void bootRetryResetsOnNewGeneration() {
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.READY,
        BackgroundWatchdogPolicy.bootRetry(5, 7, 8, 60_000L, 999_999L));
  }

  @Test
  public void bootRetryWaitsOnClockSkew() {
    assertEquals(
        BackgroundWatchdogPolicy.BootRetry.WAIT,
        BackgroundWatchdogPolicy.bootRetry(1, 0, 0, 50_000L, 100_000L));
  }

  @Test
  public void disabledNeverRestarts() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            false, 3, 0, 7, 7, 100_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void needsThreeConsecutiveProbeFails() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 0, 0, 7, 7, 100_000L, 0L, false, false, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 2, 0, 7, 7, 100_000L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void backoffWindowBlocksEarlyRetry() {
    // attempts=0 → próxima é a 1ª (30s). last=0, now=29.999 → ainda não.
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 29_999L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 30_000L, 0L, false, false, false, true, true));
    // attempts=1 na mesma geração → próxima é a 2ª (60s).
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 1, 7, 7, 59_999L, 0L, false, false, false, true, true));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 1, 7, 7, 60_000L, 0L, false, false, false, true, true));
  }

  @Test
  public void blockedBudgetNeverRestarts() {
    for (int attempts = BackgroundWatchdogPolicy.MAX_RESTARTS;
        attempts <= BackgroundWatchdogPolicy.MAX_RESTARTS + 2;
        attempts++) {
      assertTrue(BackgroundWatchdogPolicy.isBlockedLocally(attempts));
      assertFalse(
          BackgroundWatchdogPolicy.shouldRestart(
              true, 3, attempts, 7, 7, 10_000_000L, 0L, false, false, false, true, true));
    }
    assertFalse(BackgroundWatchdogPolicy.isBlockedLocally(0));
    assertFalse(
        BackgroundWatchdogPolicy.isBlockedLocally(BackgroundWatchdogPolicy.MAX_RESTARTS - 1));
  }

  @Test
  public void manualStopStaleAndNonCandidateNeverRestart() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, true, false, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, false, true, false, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, false, false, true, true, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, false, false, false, false, true));
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 0, 7, 7, 100_000L, 0L, false, false, false, true, false));
  }

  @Test
  public void manualStartResetsBudgetByGeneration() {
    // 5 attempts na geração 7 bloqueiam a geração 7…
    assertFalse(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 5, 7, 7, 10_000_000L, 9_000_000L, false, false, false, true, true));
    // …mas start manual (geração 8) zera por definição, sem hook no serviço.
    assertEquals(0, BackgroundWatchdogPolicy.effectiveAttempts(5, 7, 8));
    assertEquals(5, BackgroundWatchdogPolicy.effectiveAttempts(5, 7, 7));
    assertEquals(0, BackgroundWatchdogPolicy.effectiveAttempts(0, 7, 7));
    assertTrue(
        BackgroundWatchdogPolicy.shouldRestart(
            true, 3, 5, 7, 8, 10_000_000L, 9_000_000L, false, false, false, true, true));
  }

  @Test
  public void failedStartRemnantReportsOnceInsteadOfIdling() {
    // currentRun setado, auth vazio, nada em andamento: aposenta.
    assertTrue(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, false, false, true, false, false));
  }

  @Test
  public void healthyOrActiveFlowsNeverReport() {
    // Com auth URL não há remanescente.
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            false, 1, false, false, false, false, true, false, false));
    // Geração zero (nada iniciado): o retire ocioso existente já cobre.
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 0, false, false, false, false, false, false, false));
    // Sem proteção não há o que aposentar por este caminho.
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, false, false, false, false, false));
  }

  @Test
  public void startingStoppingAndManualStopNeverReport() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, true, false, false, false, true, false, false));
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, true, false, false, true, false, false));
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, true, false, true, false, false));
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, false, true, true, false, false));
  }

  @Test
  public void restoreAndUnresolvedSessionsNeverReport() {
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, false, false, true, true, false));
    assertFalse(
        BackgroundWatchdogPolicy.shouldReportStalledStart(
            true, 1, false, false, false, false, true, false, true));
  }

  @Test
  public void singleHealthyPingDoesNotResetBudget() {
    // Sem sequência saudável: nunca zera.
    assertFalse(BackgroundWatchdogPolicy.shouldResetBudget(0, 100_000L));
    // 119.999s de saúde contínua: ainda não.
    assertFalse(BackgroundWatchdogPolicy.shouldResetBudget(100_000L, 219_999L));
    // 120s estáveis: zera.
    assertTrue(BackgroundWatchdogPolicy.shouldResetBudget(100_000L, 220_000L));
    assertTrue(BackgroundWatchdogPolicy.shouldResetBudget(100_000L, 500_000L));
    // Relógio para trás: nunca zera.
    assertFalse(BackgroundWatchdogPolicy.shouldResetBudget(200_000L, 100_000L));
  }
}
