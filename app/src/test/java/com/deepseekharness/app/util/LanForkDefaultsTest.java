package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

/**
 * Fresh-install detection for the fork default (LAN open, no password):
 * anything already decided or any trace of prior use fails closed to
 * LEGACY_KEPT; only a clean first run applies the fork default.
 */
public final class LanForkDefaultsTest {
  @Test
  public void decidedMarkerNeverReinterprets() {
    assertEquals(
        LanForkDefaults.Decision.ALREADY_DECIDED,
        LanForkDefaults.decide(true, true, true));
    assertEquals(
        LanForkDefaults.Decision.ALREADY_DECIDED,
        LanForkDefaults.decide(true, false, false));
  }

  @Test
  public void anyExplicitLanKeyMeansLegacyEvenWhenRestrictive() {
    // Every LAN key counts, including an explicit master-off and an empty
    // password slot: presence is a prior decision, never a default to fill.
    for (String key :
        new String[] {
          "lan_mode",
          "lan_policy",
          "lan_consent_rev",
          "lan_password_verifier_v1",
          "lan_remember_devices",
          "lan_paired_devices_v1",
          "lan_iface_modes",
          "lan_hostnames"
        }) assertEquals(
        key,
        LanForkDefaults.Decision.LEGACY_KEPT,
        LanForkDefaults.decide(false, true, false));
  }

  @Test
  public void anyPriorUseEvidenceMeansLegacy() {
    // Onboarded before, API key kept, custom workdir, updated build, or an
    // install older than the freshness window: none of these may silently
    // become an open listener, including after backup restore or corruption.
    assertEquals(
        LanForkDefaults.Decision.LEGACY_KEPT, LanForkDefaults.decide(false, false, true));
  }

  @Test
  public void cleanFirstRunAppliesForkDefault() {
    assertEquals(
        LanForkDefaults.Decision.FRESH_APPLY, LanForkDefaults.decide(false, false, false));
  }
}
