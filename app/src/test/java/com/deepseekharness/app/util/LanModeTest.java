package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

/** Global policy and per-interface exception modes. Unknown input fails closed. */
public final class LanModeTest {
  @Test
  public void globalPolicyDefaultsToPasswordAndFailsTowardAuth() {
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal(null));
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal(""));
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal("password"));
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal("PASSWORD"));
    assertEquals(LanMode.OPEN, LanMode.parseGlobal("open"));
    assertEquals(LanMode.OPEN, LanMode.parseGlobal(" OPEN "));
    // Unknown global strings must not silently open the listener.
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal("off"));
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal("inherit"));
    assertEquals(LanMode.PASSWORD, LanMode.parseGlobal("bogus"));
  }

  @Test
  public void exceptionParsingKeepsInheritForMissingAndDeniesGarbage() {
    assertEquals(LanMode.INHERIT, LanMode.parseException(null));
    assertEquals(LanMode.INHERIT, LanMode.parseException("inherit"));
    assertEquals(LanMode.INHERIT, LanMode.parseException(" INHERIT "));
    assertEquals(LanMode.PASSWORD, LanMode.parseException("password"));
    assertEquals(LanMode.OPEN, LanMode.parseException("open"));
    assertEquals(LanMode.OFF, LanMode.parseException("off"));
    // A corrupt stored value must deny, never inherit a permissive global.
    assertEquals(LanMode.OFF, LanMode.parseException(""));
    assertEquals(LanMode.OFF, LanMode.parseException("bogus"));
    assertEquals(LanMode.OPEN, LanMode.parseException(" OPEN "));
  }

  @Test
  public void inheritResolvesToGlobalAnythingElseWins() {
    assertEquals(LanMode.PASSWORD, LanMode.INHERIT.resolve(LanMode.PASSWORD));
    assertEquals(LanMode.OPEN, LanMode.INHERIT.resolve(LanMode.OPEN));
    assertEquals(LanMode.PASSWORD, LanMode.PASSWORD.resolve(LanMode.OPEN));
    assertEquals(LanMode.OPEN, LanMode.OPEN.resolve(LanMode.PASSWORD));
    assertEquals(LanMode.OFF, LanMode.OFF.resolve(LanMode.OPEN));
    assertEquals(LanMode.OFF, LanMode.INHERIT.resolve(null));
    assertEquals(LanMode.OFF, LanMode.INHERIT.resolve(LanMode.INHERIT));
  }

  @Test
  public void servesMeansPasswordOrOpen() {
    assertTrue(LanMode.PASSWORD.serves());
    assertTrue(LanMode.OPEN.serves());
    assertFalse(LanMode.OFF.serves());
    assertFalse(LanMode.INHERIT.serves());
  }
}
