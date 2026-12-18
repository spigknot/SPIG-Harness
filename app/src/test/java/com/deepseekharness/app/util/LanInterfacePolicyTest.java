package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Per-interface mode resolution matrix. New interfaces inherit the global
 * policy (including open, when expressly chosen); ambiguous input fails
 * closed and never binds.
 */
public final class LanInterfacePolicyTest {
  private static LanAddressPolicy.Candidate candidate(String name, String address) {
    return new LanAddressPolicy.Candidate(name, address, true, false, false);
  }

  private static Map<String, LanMode> exceptions(Object... pairs) {
    Map<String, LanMode> map = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], (LanMode) pairs[i + 1]);
    return map;
  }

  private static List<String> ips(List<LanInterfacePolicy.Binding> bindings) {
    List<String> out = new ArrayList<>();
    for (LanInterfacePolicy.Binding binding : bindings) out.add(binding.ip());
    return out;
  }

  @Test
  public void precedenceMatrixGlobalTimesException() {
    List<LanAddressPolicy.Candidate> candidates =
        List.of(candidate("wlan0", "192.168.1.2"), candidate("tun0", "100.100.100.100"));
    // Global password.
    assertEquals(
        List.of(LanMode.PASSWORD, LanMode.PASSWORD),
        modes(LanInterfacePolicy.resolve(candidates, LanMode.PASSWORD, Map.of())));
    assertEquals(
        List.of(LanMode.PASSWORD, LanMode.OPEN),
        modes(
            LanInterfacePolicy.resolve(
                candidates, LanMode.PASSWORD, exceptions("tun0", LanMode.OPEN))));
    assertEquals(
        List.of("192.168.1.2"),
        ips(
            LanInterfacePolicy.resolve(
                candidates, LanMode.PASSWORD, exceptions("tun0", LanMode.OFF))));
    // Global open.
    assertEquals(
        List.of(LanMode.OPEN, LanMode.OPEN),
        modes(LanInterfacePolicy.resolve(candidates, LanMode.OPEN, Map.of())));
    assertEquals(
        List.of(LanMode.PASSWORD, LanMode.OPEN),
        modes(
            LanInterfacePolicy.resolve(
                candidates, LanMode.OPEN, exceptions("wlan0", LanMode.PASSWORD))));
    assertEquals(
        List.of("192.168.1.2"),
        ips(LanInterfacePolicy.resolve(candidates, LanMode.OPEN, exceptions("tun0", LanMode.OFF))));
  }

  private static List<LanMode> modes(List<LanInterfacePolicy.Binding> bindings) {
    List<LanMode> out = new ArrayList<>();
    for (LanInterfacePolicy.Binding binding : bindings) out.add(binding.mode());
    return out;
  }

  @Test
  public void newInterfacesInheritGlobalIncludingExpressOpen() {
    List<LanAddressPolicy.Candidate> candidates =
        List.of(candidate("wlan0", "192.168.1.2"), candidate("rmnet_data0", "10.20.30.40"));
    // An interface that appears later and has no saved exception follows the
    // global policy — including open, which is only ever set expressly.
    List<LanInterfacePolicy.Binding> resolved =
        LanInterfacePolicy.resolve(candidates, LanMode.OPEN, Map.of());
    assertEquals(2, resolved.size());
    assertEquals(LanMode.OPEN, resolved.get(0).mode());
    assertEquals(LanMode.OPEN, resolved.get(1).mode());
    resolved = LanInterfacePolicy.resolve(candidates, LanMode.PASSWORD, Map.of());
    assertEquals(LanMode.PASSWORD, resolved.get(0).mode());
    assertEquals(LanMode.PASSWORD, resolved.get(1).mode());
  }

  @Test
  public void mixedModesKeepEachInterfaceSeparate() {
    List<LanAddressPolicy.Candidate> candidates =
        List.of(
            candidate("wlan0", "192.168.1.2"),
            candidate("tun0", "100.100.100.100"),
            candidate("rmnet_data0", "10.20.30.40"));
    List<LanInterfacePolicy.Binding> resolved =
        LanInterfacePolicy.resolve(
            candidates,
            LanMode.PASSWORD,
            exceptions("tun0", LanMode.OPEN, "rmnet_data0", LanMode.OFF));
    assertEquals(2, resolved.size());
    assertEquals("192.168.1.2", resolved.get(0).ip());
    assertEquals("wlan0", resolved.get(0).ifName());
    assertEquals(LanMode.PASSWORD, resolved.get(0).mode());
    assertEquals("100.100.100.100", resolved.get(1).ip());
    assertEquals("tun0", resolved.get(1).ifName());
    assertEquals(LanMode.OPEN, resolved.get(1).mode());
  }

  @Test
  public void ambiguousInputFailsClosed() {
    List<LanAddressPolicy.Candidate> candidates = new ArrayList<>();
    candidates.add(candidate("wlan0", "192.168.1.2"));
    candidates.add(candidate("tun0", ""));
    candidates.add(candidate("tun1", null));
    candidates.add(null);
    Map<String, LanMode> exceptions = new LinkedHashMap<>();
    exceptions.put("wlan0", null);
    List<LanInterfacePolicy.Binding> resolved =
        LanInterfacePolicy.resolve(candidates, LanMode.PASSWORD, exceptions);
    assertEquals(List.of("192.168.1.2"), ips(resolved));
    // A null global can only deny.
    assertTrue(
        LanInterfacePolicy.resolve(List.of(candidate("wlan0", "192.168.1.2")), null, Map.of())
            .isEmpty());
    assertTrue(LanInterfacePolicy.resolve(null, LanMode.PASSWORD, Map.of()).isEmpty());
    assertTrue(LanInterfacePolicy.resolve(List.of(), LanMode.PASSWORD, null).isEmpty());
  }

  @Test
  public void rebindDiffKeepsDropsAndAddsExactly() {
    var desired =
        LanInterfacePolicy.resolve(
            List.of(
                candidate("wlan0", "192.168.1.2"),
                candidate("tun0", "100.100.100.100"),
                candidate("eth0", "10.0.0.2")),
            LanMode.PASSWORD,
            Map.of());
    // Steady state: everything already held.
    var steady =
        LanInterfacePolicy.diff(desired, List.of("192.168.1.2", "100.100.100.100", "10.0.0.2"));
    assertTrue(steady.gone().isEmpty());
    assertTrue(steady.fresh().isEmpty());
    assertEquals(3, steady.keep().size());
    // Interface vanish + new arrival in one change.
    var changed = LanInterfacePolicy.diff(desired, List.of("192.168.1.2", "10.9.9.9"));
    assertEquals(List.of("10.9.9.9"), changed.gone());
    assertEquals(1, changed.keep().size());
    assertEquals("192.168.1.2", changed.keep().get(0).ip());
    assertEquals(
        List.of("100.100.100.100", "10.0.0.2"),
        changed.fresh().stream().map(LanInterfacePolicy.Binding::ip).toList());
    // Empty current set binds everything; null inputs bind nothing but fail safe.
    assertEquals(3, LanInterfacePolicy.diff(desired, List.of()).fresh().size());
    assertTrue(LanInterfacePolicy.diff(desired, null).gone().isEmpty());
    var empty = LanInterfacePolicy.diff(null, List.of("192.168.1.2"));
    assertEquals(List.of("192.168.1.2"), empty.gone());
    assertTrue(empty.fresh().isEmpty() && empty.keep().isEmpty());
  }

  @Test
  public void addressReusedByAnotherInterfaceMustNotKeepOldPolicy() {
    String ip = "192.0.2.7";
    var old = new LanInterfacePolicy.Binding(ip, "wifi", LanMode.OPEN);
    var held = Map.of(ip, old);
    for (var mode : List.of(LanMode.OPEN, LanMode.PASSWORD, LanMode.OFF)) {
      var desired =
          LanInterfacePolicy.resolve(
              List.of(candidate("vpn", ip)), LanMode.OPEN, Map.of("vpn", mode));
      var plan = LanInterfacePolicy.diffBindings(desired, held);
      assertTrue("an IP alone does not identify its interface", plan.keep().isEmpty());
      assertEquals(List.of(ip), plan.gone());
      assertEquals(desired, plan.fresh());
      if (mode == LanMode.OFF) assertTrue(plan.fresh().isEmpty());
      else assertEquals(new LanInterfacePolicy.Binding(ip, "vpn", mode), plan.fresh().get(0));
    }
  }

  @Test
  public void retryReconcilesACompleteSnapshotButNeverTreatsUnknownAsEmpty() {
    var old = new LanInterfacePolicy.Binding("192.0.2.1", "wifi", LanMode.OPEN);
    var held = Map.of(old.ip(), old);
    var vpn = candidate("vpn", "198.51.100.2");
    var current = LanAddressPolicy.discover(List.of(vpn));
    var exceptions = Map.of("vpn", LanMode.PASSWORD);
    for (var failure :
        List.of(LanAddressPolicy.Failure.PERMISSION, LanAddressPolicy.Failure.INTERFACES)) {
      var denied = new LanAddressPolicy.Discovery(List.of(), List.of(), failure);
      assertNull(LanInterfacePolicy.reconcile(denied, LanMode.OPEN, exceptions, held, true));
    }
    var plan = LanInterfacePolicy.reconcile(current, LanMode.OPEN, exceptions, held, true);
    assertNotNull("known replacement must not wait for another network event", plan);
    assertEquals(List.of(old.ip()), plan.gone());
    assertEquals(
        List.of(new LanInterfacePolicy.Binding(vpn.address(), "vpn", LanMode.PASSWORD)),
        plan.fresh());
  }

  @Test
  public void hostnameTablesRoundTripAndSkipGarbage() {
    java.util.Map<String, java.util.List<String>> table = new java.util.LinkedHashMap<>();
    table.put("wlan0", java.util.List.of("OnePlus15", "oneplus15.", "phone.tailnet.ts.net"));
    table.put("tun0", java.util.List.of("*.evil", "bad_name", "ok-name"));
    table.put("bad iface", java.util.List.of("x"));
    table.put("", java.util.List.of("y"));
    String raw = LanInterfacePolicy.serializeHostnames(table);
    java.util.Map<String, java.util.List<String>> parsed = LanInterfacePolicy.parseHostnames(raw);
    assertEquals(java.util.List.of("oneplus15", "phone.tailnet.ts.net"), parsed.get("wlan0"));
    assertEquals(java.util.List.of("ok-name"), parsed.get("tun0"));
    assertFalse(parsed.containsKey("bad iface"));
    assertFalse(parsed.containsKey(""));
    // Malformed lines never poison the whole table.
    java.util.Map<String, java.util.List<String>> tolerant =
        LanInterfacePolicy.parseHostnames("wlan0=oneplus15\nbroken-line\ntun0=a,b,a\n=noname\nlo=");
    assertEquals(java.util.List.of("oneplus15"), tolerant.get("wlan0"));
    assertEquals(java.util.List.of("a", "b"), tolerant.get("tun0"));
    assertEquals(2, tolerant.size());
    assertTrue(LanInterfacePolicy.parseHostnames(null).isEmpty());
    assertTrue(LanInterfacePolicy.serializeHostnames(null).isEmpty());
  }

  @Test
  public void requiresPasswordOnlyWhenSomeInterfaceDemandsIt() {
    // Null or password global always needs a password, regardless of exceptions.
    assertTrue(LanInterfacePolicy.requiresPassword(null, Map.of()));
    assertTrue(LanInterfacePolicy.requiresPassword(LanMode.PASSWORD, Map.of()));
    assertTrue(
        LanInterfacePolicy.requiresPassword(LanMode.PASSWORD, exceptions("tun0", LanMode.OPEN)));
    // An open global needs one only when an explicit per-interface exception
    // demands it; INHERIT and OFF never do.
    assertFalse(LanInterfacePolicy.requiresPassword(LanMode.OPEN, null));
    assertFalse(LanInterfacePolicy.requiresPassword(LanMode.OPEN, Map.of()));
    assertFalse(
        LanInterfacePolicy.requiresPassword(LanMode.OPEN, exceptions("tun0", LanMode.OPEN)));
    assertFalse(LanInterfacePolicy.requiresPassword(LanMode.OPEN, exceptions("tun0", LanMode.OFF)));
    assertFalse(
        LanInterfacePolicy.requiresPassword(LanMode.OPEN, exceptions("tun0", LanMode.INHERIT)));
    assertTrue(
        LanInterfacePolicy.requiresPassword(LanMode.OPEN, exceptions("tun0", LanMode.PASSWORD)));
  }

  @Test
  public void duplicateAddressBindsOnceKeepingFirstInterface() {
    List<LanInterfacePolicy.Binding> resolved =
        LanInterfacePolicy.resolve(
            List.of(candidate("wlan0", "192.168.1.2"), candidate("eth0", "192.168.1.2")),
            LanMode.PASSWORD,
            Map.of());
    assertEquals(1, resolved.size());
    assertEquals("wlan0", resolved.get(0).ifName());
  }
}
