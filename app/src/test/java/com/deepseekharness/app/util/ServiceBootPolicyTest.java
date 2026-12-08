package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Boot explícito independente: desligado por padrão, sem Activity, sem bypass de gate.
 *
 * <p>Boot apenas ARMA; Node só inicia no caminho visível normal. Não condiciona a LAN/entryTarget.
 */
public class ServiceBootPolicyTest {

  @Test
  public void disabledOptionNeverArms() {
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", false, true));
    assertEquals(
        ServiceBootPolicy.BootDecision.IGNORE,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", false, false));
  }

  @Test
  public void bootCompletedWithOptInAndWelcomedArms() {
    assertEquals(
        ServiceBootPolicy.BootDecision.ARM,
        ServiceBootPolicy.decide("android.intent.action.BOOT_COMPLETED", true, true));
  }

  @Test
  public void bootWithoutWelcomeNeverArms() {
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
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, false, false, false, false,
            true));
  }

  @Test
  public void consumeRespectsManualStopAndBlock() {
    // userStopped / stopping / restartBlocked limpam o ARM: nunca ressuscita stop manual.
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, true, false, false, false, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, true, false, false, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, false, true, false, false,
            true));
  }

  @Test
  public void consumeRequiresOptInWelcomedArmedAndEnvironment() {
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(false, true, true, false, false, false, false, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, false, true, false, false, false, false, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, false, false, false, false, false, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, false, false, false, false,
            false));
  }

  @Test
  public void consumeWaitsForRestoreAndUnresolvedSession() {
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, false, false, true, false,
            true));
    assertFalse(
        ServiceBootPolicy.shouldConsumeArm(true, true, true, false, false, false, false, true,
            true));
  }

  @Test
  public void consumeDecisionDistinguishesClearFromKeep() {
    // Stop/bloqueio/opt-out → limpa sem iniciar.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(true, true, true, true, false, false, false, false,
            true));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CLEAR_WITHOUT_START,
        ServiceBootPolicy.consumeDecision(false, true, true, false, false, false, false, false,
            true));
    // Ambiente ainda não pronto → mantém para tentar após manutenção.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.KEEP_ARMED,
        ServiceBootPolicy.consumeDecision(true, true, true, false, false, false, false, false,
            false));
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.KEEP_ARMED,
        ServiceBootPolicy.consumeDecision(true, true, false, false, false, false, false, false,
            true));
    // Gate livre → consome e inicia via caminho visível.
    assertEquals(
        ServiceBootPolicy.ConsumeDecision.CONSUME_AND_START,
        ServiceBootPolicy.consumeDecision(true, true, true, false, false, false, false, false,
            true));
  }
}
