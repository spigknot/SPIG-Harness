package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Automatic Tailscale name scope: only the device's own 100.64/10 addresses on
 * the verified VPN interface are eligible; carrier CGNAT, Wi-Fi, IPv6 and
 * down interfaces are never queried. Auto names merge under manual rules and
 * never reinterpret modes.
 */
public final class LanTailscaleNamesTest {
  private static LanAddressPolicy.Candidate candidate(
      String name, String address, boolean up, boolean loopback, boolean p2p) {
    return new LanAddressPolicy.Candidate(name, address, up, loopback, p2p);
  }

  @Test
  public void onlyOwnTailscaleAddressesOnTheVpnInterfaceAreEligible() {
    java.util.List<LanAddressPolicy.Candidate> entries =
        List.of(
            candidate("tun0", "100.114.88.45", true, false, true),
            candidate("wlan0", "192.168.1.20", true, false, false),
            candidate("rmnet_data0", "100.95.0.3", true, false, false),
            candidate("tun0", "fe80::1", true, false, true),
            candidate("tun0", "100.114.88.46", false, false, true),
            candidate("lo", "127.0.0.1", true, true, false));
    assertEquals(
        List.of("100.114.88.45"), LanTailscaleNames.candidates(entries, "tun0"));
    // A swapped or absent VPN yields nothing: no cross-interface leakage.
    assertTrue(LanTailscaleNames.candidates(entries, "tun9").isEmpty());
    assertTrue(LanTailscaleNames.candidates(entries, null).isEmpty());
    assertTrue(LanTailscaleNames.candidates(null, "tun0").isEmpty());
  }

  @Test
  public void shortFormNeedsAVerifiedSuffix() {
    assertEquals(
        "oneplus15",
        LanTailscaleNames.shortFromFqdn("oneplus15.tailnet.ts.net", List.of("tailnet.ts.net")));
    assertEquals(
        "oneplus15",
        LanTailscaleNames.shortFromFqdn("Oneplus15.Tailnet.TS.NET.", List.of("tailnet.ts.net")));
    // Unknown suffix: no short form is invented.
    assertNull(LanTailscaleNames.shortFromFqdn("other.example.com", List.of("tailnet.ts.net")));
    assertNull(LanTailscaleNames.shortFromFqdn("oneplus15.tailnet.ts.net", List.of()));
    assertNull(LanTailscaleNames.shortFromFqdn("oneplus15.tailnet.ts.net", null));
    // Wildcards and garbage never become short names.
    assertNull(LanTailscaleNames.shortFromFqdn("*.tailnet.ts.net", List.of("tailnet.ts.net")));
    assertNull(LanTailscaleNames.shortFromFqdn("bad_name.tailnet.ts.net", List.of("tailnet.ts.net")));
    assertNull(LanTailscaleNames.shortFromFqdn("", List.of("tailnet.ts.net")));
    assertNull(LanTailscaleNames.shortFromFqdn(null, List.of("tailnet.ts.net")));
  }

  @Test
  public void autoNamesUnionUnderManualRulesWithoutTouchingModes() {
    // Manual entries stay exactly as the operator wrote them; auto names only
    // fill gaps. Modes are resolved elsewhere and never see this table.
    assertEquals(
        List.of("office", "oneplus15", "oneplus15.tailnet.ts.net"),
        LanTailscaleNames.union(
            List.of("office"), List.of("oneplus15", "oneplus15.tailnet.ts.net")));
    assertEquals(
        List.of("oneplus15"),
        LanTailscaleNames.union(List.of("oneplus15"), List.of("oneplus15", "ONEPLUS15.")));
    assertEquals(List.of("office"), LanTailscaleNames.union(List.of("office"), null));
    assertEquals(List.of("oneplus15"), LanTailscaleNames.union(null, List.of("oneplus15")));
    assertTrue(LanTailscaleNames.union(null, null).isEmpty());
  }

  @Test
  public void tailscaleRangeBoundariesAreExact() {
    // 100.64.0.0/10 only: carrier or private addresses nearby never qualify.
    assertEquals(
        List.of("100.64.0.1", "100.127.255.254"),
        LanTailscaleNames.candidates(
            List.of(
                candidate("tun0", "100.64.0.1", true, false, true),
                candidate("tun0", "100.127.255.254", true, false, true),
                candidate("tun0", "100.63.255.255", true, false, true),
                candidate("tun0", "100.128.0.1", true, false, true),
                candidate("tun0", "10.0.0.2", true, false, true)),
            "tun0"));
  }
}
