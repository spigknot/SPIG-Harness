package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

public final class LanCookieHeaderTest {
  private static final String TOKEN = "a".repeat(43);

  @Test
  public void rememberedPairingSetsTwelveHoursSessionDoesNot() {
    String remembered = LanCookieHeader.build("dsha_lan", TOKEN, true);
    assertTrue(remembered.startsWith("dsha_lan=" + TOKEN + ";"));
    assertTrue(remembered.contains("Max-Age=43200"));
    assertTrue(remembered.contains("HttpOnly"));
    assertTrue(remembered.contains("SameSite=Strict"));

    String session = LanCookieHeader.build("dsha_lan", TOKEN, false);
    assertTrue(session.startsWith("dsha_lan=" + TOKEN + ";"));
    assertFalse(session.contains("Max-Age"));
    assertTrue(session.contains("HttpOnly"));
    assertTrue(session.contains("SameSite=Strict"));
  }

  @Test
  public void absentOrMalformedCredentialBuildsNothing() {
    assertEquals("", LanCookieHeader.build("dsha_lan", null, true));
    assertEquals("", LanCookieHeader.build("dsha_lan", "", true));
    assertEquals("", LanCookieHeader.build("dsha_lan", "short", true));
    assertEquals("", LanCookieHeader.build(null, TOKEN, true));
    assertEquals("", LanCookieHeader.build("", TOKEN, true));
  }
}
