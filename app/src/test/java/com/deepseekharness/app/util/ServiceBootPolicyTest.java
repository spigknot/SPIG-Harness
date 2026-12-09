package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Boot explícito independente: desligado por padrão, sem Activity, sem bypass de gate.
 *
 * <p>BOOT_COMPLETED tenta foreground service de verdade; só arma fallback quando negado. Sem
 * auto-ressurreição de stop manual (sentinel via canAutoRestart). Não condiciona a
 * LAN/entryTarget/aba remota.
 */
public class ServiceBootPolicyTest {

  @Test
  public void disabledOptionNeverTriesForeground() {
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", false, true));
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", false, false));
  }

  @Test
  public void bootCompletedWithOptInAndWelcomedTriesForeground() {
    assertEquals(
        ServiceBootPolicy.BootDecision.TRY_FOREGROUND,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", true, true));
  }

  @Test
  public void freshInstallDefaultOnStillRequiresOnboarding() {
    // Default-ON do fresh install não bypassa o gate: sem welcomed, nunca tenta.
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", true, false));
  }

  @Test
  public void bootWithoutWelcomeNeverTriesForeground() {
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", true, false));
  }

  @Test
  public void lockedBootAlwaysDefersWithoutTouchingPrefs() {
    assertEquals(
        ServiceBootPolicy.BootDecision.DEFER_LOCKED,
        ServiceBootPolicy.decide(
            "android.intent.action.LOCKED_BOOT_COMPLETED", true, true));
    assertEquals(
        ServiceBootPolicy.BootDecision.DEFER_LOCKED,
        ServiceBootPolicy.decide(
            "android.intent.action.LOCKED_BOOT_COMPLETED", false, false));
  }

  @Test
  public void packageReplacedNeverAutoStarts() {
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.MY_PACKAGE_REPLACED", true, true));
  }

  @Test
  public void nullOrUnknownActionIsIgnored() {
    assertEquals(ServiceBootPolicy.BootDecision.IGNORE, ServiceBootPolicy.decide(null, true, true));
    assertEquals(ServiceBootPolicy.BootDecision.IGNORE, ServiceBootPolicy.decide("", true, true));
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.SCREEN_ON", true, true));
  }

  @Test
  public void consumeRequiresEveryGate() {
    assertTrue(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, false, false, true, false, true));
  }

  @Test
  public void consumeRespectsManualStopAndBlock() {
    // userStopped / stopping / restartBlocked limpam o ARM: nunca ressuscita stop manual.
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, true, false, false, false, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, true, false, false, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, true, false, false, true, false, true));
  }

  @Test
  public void consumeNeverResurrectsStopSentinel() {
    // Sentinel em arquivo (canAutoRestart false) com memória limpa pós-reboot: nunca auto-inicia.
    // O próximo boot re-arma se o opt-in continuar; a via manual (ticket) segue explícita.
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, false, false, true, false, false));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(
            true, true, true, false, false, false, false, false, true, false, false));
  }

  @Test
  public void consumeRequiresOptInWelcomedArmedAndEnvironment() {
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            false, true, true, false, false, false, false, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, false, true, false, false, false, false, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, false, false, false, false, false, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, false, false, false, false, true));
  }

  @Test
  public void consumeWaitsForRestoreAndUnresolvedSession() {
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, true, false, true, false, true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, false, true, true, false, true));
  }

  @Test
  public void consumeClearsWhenRuntimeAlreadyActive() {
    // Visível venceu a corrida (ou boot FGS já admitiu): sem segundo start.
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(
            true, true, true, false, false, false, false, false, true, true, true));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(
            true, true, true, false, false, false, false, false, true, true, true));
  }

  @Test
  public void consumeDecisionDistinguishesClearFromKeep() {
    // Stop/bloqueio/opt-out/sentinel/runtime ativo → limpa sem iniciar.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(
            true, true, true, true, false, false, false, false, true, false, true));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(
            false, true, true, false, false, false, false, false, true, false, true));
    // Ambiente ainda não pronto → mantém para tentar após manutenção.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.KEEP_ARMED,
        ServiceBootPolicy.consumeDecision(
            true, true, true, false, false, false, false, false, false, false, true));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.KEEP_ARMED,
        ServiceBootPolicy.consumeDecision(
            true, true, false, false, false, false, false, false, true, false, true));
    // Gate livre → consome e inicia via caminho visível.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CONSUME_AND_START,
        ServiceBootPolicy.consumeDecision(
            true, true, true, false, false, false, false, false, true, false, true));
  }
}
