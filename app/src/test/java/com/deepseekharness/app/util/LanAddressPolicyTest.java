package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

/**
 * Global address selection: every usable unicast address on every up,
 * non-loopback interface is a candidate — Wi-Fi, VPN mesh, Ethernet, cellular
 * and hotspot, IPv4 and usable IPv6 alike. Nothing is inferred from names and
 * no DNS lookup is ever triggered.
 */
public class LanAddressPolicyTest {
  private static LanAddressPolicy.Candidate candidate(String name, String address) {
    return new LanAddressPolicy.Candidate(name, address, true, false, false);
  }

  @Test
  public void wifiSortsFirstButEveryInterfaceClassIsIncluded() {
    var candidates =
        java.util.List.of(
            candidate("rmnet_data0", "10.20.30.40"),
            candidate("tun0", "100.100.100.100"),
            candidate("eth0", "203.0.113.5"),
            candidate("ppp0", "198.51.100.7"),
            candidate("wlan0", "192.168.1.2"));
    assertEquals(
        java.util.List.of(
            "192.168.1.2", "203.0.113.5", "198.51.100.7", "10.20.30.40", "100.100.100.100"),
        LanAddressPolicy.discover(candidates).addresses());
    assertEquals("192.168.1.2", LanAddressPolicy.choose(candidates));
  }

  @Test
  public void pointToPointCellularAndVpnAddressesAreNoLongerExcluded() {
    assertEquals(
        java.util.List.of("10.20.30.40"),
        LanAddressPolicy.discover(
                java.util.List.of(
                    new LanAddressPolicy.Candidate(
                        "rmnet_data0", "10.20.30.40", true, false, true)))
            .addresses());
    assertEquals(
        java.util.List.of("100.100.100.100"),
        LanAddressPolicy.discover(
                java.util.List.of(
                    new LanAddressPolicy.Candidate("tun0", "100.100.100.100", true, false, true)))
            .addresses());
  }

  @Test
  public void downLoopbackLinkLocalMulticastAndUnspecifiedStayUnavailable() {
    assertNull(
        LanAddressPolicy.choose(
            java.util.List.of(
                new LanAddressPolicy.Candidate("wlan0", "192.168.1.2", false, false, false),
                new LanAddressPolicy.Candidate("wifi0", "192.168.1.3", true, true, false),
                candidate("lo", "127.0.0.1"),
                candidate("wlan0", "224.0.0.251"),
                candidate("wlan0", "0.0.0.0"),
                candidate("wlan0", "::1"),
                candidate("wlan0", "::"),
                candidate("wlan0", "fe80::1"),
                candidate("wlan0", "ff02::1"),
                candidate("wlan0", "not-a-literal"),
                candidate("wlan0", "phone.local"),
                candidate("wlan0", "192.168.1.2:3080"),
                candidate("wlan1", null),
                candidate("wlan2", ""))));
  }

  @Test
  public void usableIpv4CoversEveryUnicastFamily() {
    for (String ip :
        new String[] {
          "10.0.0.1",
          "172.16.0.1",
          "192.168.0.1",
          "100.64.0.1",
          "100.127.255.255",
          "8.8.8.8",
          "203.0.113.5",
          "198.51.100.7",
          "192.0.2.1",
          "169.254.1.1"
        }) assertTrue(ip, LanAddressPolicy.usableIpv4(ip));
    for (String ip :
        new String[] {
          "127.0.0.1",
          "224.0.0.251",
          "0.0.0.0",
          "255.255.255.255",
          "10.256.0.1",
          "10.0.0",
          "phone.local",
          "evil.invalid",
          "2001:db8::1",
          "::1",
          null,
          "",
          " 10.0.0.1",
          "10.0.0.1\n"
        }) assertFalse(ip, LanAddressPolicy.usableIpv4(ip));
  }

  @Test
  public void usableIpv6CoversGlobalUnicastAndUniqueLocalOnly() {
    for (String ip :
        new String[] {"2001:db8::2", "2001:4860:4860::8888", "fd00::1", "fc12:3456::1"})
      assertTrue(ip, LanAddressPolicy.usableIpv6(ip));
    for (String ip :
        new String[] {
          "::1",
          "::",
          "fe80::1",
          "fe80::2%wlan0",
          "ff02::1",
          "ff00::1",
          "not:a:literal",
          "2001:db8:::2",
          "192.168.0.1",
          "phone.local",
          null,
          "",
          "::ffff:1.2.3.4"
        }) assertFalse(ip, LanAddressPolicy.usableIpv6(ip));
  }

  @Test
  public void entriesExposeInterfaceNamesForPerInterfacePolicy() {
    var discovery =
        LanAddressPolicy.discover(
            java.util.List.of(
                candidate("tun0", "100.100.100.100"), candidate("wlan0", "192.168.1.2")));
    assertEquals(2, discovery.entries().size());
    assertEquals("wlan0", discovery.entries().get(0).interfaceName());
    assertEquals("192.168.1.2", discovery.entries().get(0).address());
    assertEquals("tun0", discovery.entries().get(1).interfaceName());
  }

  @Test
  public void allEligibleAddressesAreStableDeduplicatedAndWifiFirst() {
    var discovery =
        LanAddressPolicy.discover(
            java.util.List.of(
                candidate("eth0", "10.2.0.2"),
                candidate("wlan0", "192.168.1.3"),
                candidate("wlan0", "192.168.1.2"),
                candidate("wifi1", "192.168.1.2"),
                candidate("rmnet_data0", "10.20.30.40"),
                candidate("tun0", "10.3.0.2")));
    assertEquals(
        java.util.List.of("192.168.1.2", "192.168.1.3", "10.2.0.2", "10.20.30.40", "10.3.0.2"),
        discovery.addresses());
    assertEquals(LanAddressPolicy.Failure.NONE, discovery.failure());
  }

  @Test
  public void globalUnicastIpv6IsServedAlongsideIpv4() {
    var discovery =
        LanAddressPolicy.discover(
            java.util.List.of(
                candidate("wlan0", "2001:db8::2"), candidate("wlan0", "192.168.1.2")));
    assertEquals(java.util.List.of("192.168.1.2", "2001:db8::2"), discovery.addresses());
  }
}
