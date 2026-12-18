package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Explicit opt-in identities: the operator approves an exact short+FQDN pair
 * (plus, when configured, the expected local IP). Only a live confirmation of
 * that exact pair against the currently held address may auto-apply it —
 * unknown PTR/A output never auto-applies anywhere.
 */
public final class LanAutoIdentityTest {
  @Test
  public void approveValidatesPairAndIp() {
    LanAutoIdentity.Approval approved =
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", "100.114.88.45");
    assertNotNull(approved);
    assertEquals("tun0", approved.ifName());
    assertEquals("oneplus15.tailnet.ts.net", approved.fqdn());
    assertEquals("oneplus15", approved.shortName());
    assertEquals("100.114.88.45", approved.expectedIp());
    // Case and trailing dot are normalized, not rejected.
    assertNotNull(LanAutoIdentity.approve("tun0", "Oneplus15.Tailnet.TS.NET.", "ONEPLUS15", null));
  }

  @Test
  public void approveRejectsAnythingElse() {
    assertNull(LanAutoIdentity.approve(null, "oneplus15.tailnet.ts.net", "oneplus15", null));
    assertNull(LanAutoIdentity.approve("", "oneplus15.tailnet.ts.net", "oneplus15", null));
    assertNull(LanAutoIdentity.approve("tun0", null, "oneplus15", null));
    assertNull(LanAutoIdentity.approve("tun0", "*.tailnet.ts.net", "x", null));
    assertNull(LanAutoIdentity.approve("tun0", "bad_name.ts.net", "x", null));
    assertNull(LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", null, null));
    assertNull(LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "other", null));
    assertNull(
        LanAutoIdentity.approve(
            "tun0", "oneplus15.tailnet.ts.net", "oneplus15.tailnet.ts.net.evil", null));
    assertNull(
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", "999.1.1.1"));
    assertNull(
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", "not-an-ip"));
  }

  @Test
  public void matchesRequiresExactPairAndHeldIp() {
    LanAutoIdentity.Approval pinned =
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", "100.114.88.45");
    assertNotNull(pinned);
    assertTrue(LanAutoIdentity.matches(pinned, "oneplus15.tailnet.ts.net", "100.114.88.45"));
    assertTrue(LanAutoIdentity.matches(pinned, "Oneplus15.Tailnet.TS.NET.", "100.114.88.45"));
    assertFalse(LanAutoIdentity.matches(pinned, "other.tailnet.ts.net", "100.114.88.45"));
    assertFalse(LanAutoIdentity.matches(pinned, "oneplus15.tailnet.ts.net", "100.114.88.99"));
    assertFalse(LanAutoIdentity.matches(null, "oneplus15.tailnet.ts.net", "100.114.88.45"));
    // Without a pinned IP any currently held address confirms, foreign ones never do.
    LanAutoIdentity.Approval floating =
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", null);
    assertNotNull(floating);
    assertTrue(LanAutoIdentity.matches(floating, "oneplus15.tailnet.ts.net", "100.114.88.45"));
    assertTrue(LanAutoIdentity.matches(floating, "oneplus15.tailnet.ts.net", "100.64.0.9"));
  }

  @Test
  public void serializeRoundTripDropsGarbage() {
    java.util.Map<String, LanAutoIdentity.Approval> table = new java.util.LinkedHashMap<>();
    table.put(
        "tun0",
        LanAutoIdentity.approve("tun0", "oneplus15.tailnet.ts.net", "oneplus15", "100.114.88.45"));
    String raw = LanAutoIdentity.serialize(table);
    assertTrue(raw.contains("tun0=oneplus15.tailnet.ts.net,oneplus15,100.114.88.45"));
    Map<String, LanAutoIdentity.Approval> back =
        LanAutoIdentity.parse(raw + "\nbroken-line\ntun1=a");
    assertEquals(1, back.size());
    assertEquals("oneplus15", back.get("tun0").shortName());
    assertTrue(LanAutoIdentity.parse(null).isEmpty());
    assertTrue(LanAutoIdentity.parse("").isEmpty());
  }
}
