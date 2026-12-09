package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

/**
 * Versioned LAN consent: legacy enablement without a recorded revision stays
 * closed; modern toggles and restarts preserve a recorded revision.
 */
public final class LanConsentTest {
  @Test
  public void legacyEnablementWithoutConsentStaysClosed() {
    // Pre-consent installs (or wiped prefs): master on, no revision recorded.
    assertFalse(LanConsent.effective(true, 0));
    assertFalse(LanConsent.effective(true, -1));
  }

  @Test
  public void modernTogglesAndRestartsPreserveTheOption() {
    assertTrue(LanConsent.effective(true, LanConsent.CURRENT_REVISION));
    assertFalse(LanConsent.effective(false, LanConsent.CURRENT_REVISION));
    assertFalse(LanConsent.effective(false, 0));
  }

  @Test
  public void unknownRevisionsFailClosed() {
    // A newer revision this code does not understand, or a corrupt value,
    // must not silently enable the listener.
    assertFalse(LanConsent.effective(true, LanConsent.CURRENT_REVISION + 1));
    assertFalse(LanConsent.effective(true, Integer.MAX_VALUE));
    assertFalse(LanConsent.effective(true, Integer.MIN_VALUE));
  }
}
