package com.deepseekharness.app;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

public class LanRequestOriginTest {
  private static final List<String> HOST = List.of("192.168.1.5:3082");

  private boolean allowed(List<String> host, List<String> origin, List<String> site, boolean ws) {
    return LanRequestOrigin.allowed(host, origin, site, "192.168.1.5", 3082, ws);
  }

  private boolean allowedShared(
      List<String> host, List<String> origin, List<String> site, boolean ws) {
    return LanRequestOrigin.allowed(host, origin, site, "192.168.1.5", 3080, ws);
  }

  @Test
  public void sameOriginAndNavigationAreAllowedButRebindingAndCrossOriginAreNot() {
    assertTrue(allowed(HOST, List.of(), List.of("none"), false));
    assertTrue(allowed(HOST, List.of("http://192.168.1.5:3082"), List.of("same-origin"), true));
    assertFalse(allowed(HOST, List.of("http://attacker.example"), List.of(), false));
    assertFalse(allowed(HOST, List.of("http://attacker.example"), List.of(), true));
    assertFalse(allowed(HOST, List.of(), List.of("cross-site"), false));
    assertFalse(allowed(HOST, List.of(), List.of("same-site"), false));
    assertFalse(allowed(HOST, List.of(), List.of(), true));
    assertFalse(allowed(List.of("attacker.example:3082"), List.of(), List.of(), false));
    assertFalse(allowed(List.of("192.168.1.6:3082"), List.of(), List.of(), false));
    assertFalse(
        allowed(
            HOST, List.of("http://192.168.1.5:3082", "http://attacker.example"), List.of(), false));
  }

  @Test
  public void sharedPortRejectsLocalhostSpoofFromTheNetwork() {
    List<String> lanHost = List.of("192.168.1.5:3080");
    // Same-origin LAN navigation and WebSocket upgrade on the shared port.
    assertTrue(allowedShared(lanHost, List.of(), List.of("none"), false));
    assertTrue(
        allowedShared(
            lanHost, List.of("http://192.168.1.5:3080"), List.of("same-origin"), true));
    // A network peer must not bypass LAN auth by claiming a loopback Host.
    assertFalse(
        allowedShared(List.of("127.0.0.1:3080"), List.of(), List.of("none"), false));
    assertFalse(
        allowedShared(List.of("localhost:3080"), List.of(), List.of("none"), false));
    // A loopback Origin on a LAN socket is equally rejected.
    assertFalse(
        allowedShared(lanHost, List.of("http://127.0.0.1:3080"), List.of("same-origin"), true));
    assertFalse(
        allowedShared(
            List.of("127.0.0.1:3080"),
            List.of("http://192.168.1.5:3080"),
            List.of("same-origin"),
            false));
  }

  private boolean allowedV6(
      List<String> host, List<String> origin, List<String> site, boolean ws) {
    return LanRequestOrigin.allowed(host, origin, site, "2001:db8::2", 3080, ws);
  }

  @Test
  public void ipv6SocketsRequireBracketedExactMatch() {
    List<String> host = List.of("[2001:db8::2]:3080");
    assertTrue(allowedV6(host, List.of(), List.of("none"), false));
    assertTrue(
        allowedV6(host, List.of("http://[2001:db8::2]:3080"), List.of("same-origin"), true));
    // Unbracketed, spoofed, or non-literal Host values fail closed.
    assertFalse(
        allowedV6(List.of("2001:db8::2:3080"), List.of(), List.of("none"), false));
    assertFalse(allowedV6(List.of("[2001:db8::3]:3080"), List.of(), List.of("none"), false));
    assertFalse(allowedV6(List.of("[::1]:3080"), List.of(), List.of("none"), false));
    assertFalse(
        allowedV6(
            host, List.of("http://[2001:db8::3]:3080"), List.of("same-origin"), false));
  }

  @Test
  public void magicDnsNamesNeverPassOnAnySocket() {
    // VPN MagicDNS names resolve only inside the mesh DNS; the proxy never
    // resolves names, so the numeric address URL must be used instead.
    assertFalse(
        allowedShared(List.of("phone.tailnet.ts.net:3080"), List.of(), List.of("none"), false));
    assertFalse(
        allowedV6(List.of("[phone.tailnet.ts.net]:3080"), List.of(), List.of("none"), false));
    assertFalse(
        LanRequestOrigin.allowed(
            List.of("phone.tailnet.ts.net:3080"), List.of(), List.of(), "tun0", 3080, false));
    assertFalse(
        LanRequestOrigin.allowed(List.of(), List.of(), List.of(), "tun0", 3080, false));
  }

  @Test
  public void hostnamesNeverPassBecauseNoDnsIsConsulted() {
    List<String> lanHost = List.of("192.168.1.5:3080");
    // The authority check is an exact numeric IP:port match against the
    // accepting socket. Names cannot equal it, so they fail closed without
    // any DNS lookup that an attacker could influence.
    assertFalse(allowedShared(List.of("phone.local:3080"), List.of(), List.of("none"), false));
    assertFalse(allowedShared(List.of("Phone.Local:3080"), List.of(), List.of("none"), false));
    assertFalse(allowedShared(List.of("[::1]:3080"), List.of(), List.of("none"), false));
    assertFalse(
        allowedShared(
            lanHost, List.of("http://phone.local:3080"), List.of("same-origin"), false));
    assertFalse(
        allowedShared(List.of("user@192.168.1.5:3080"), List.of(), List.of("none"), false));
  }
}
