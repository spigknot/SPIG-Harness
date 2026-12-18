package com.deepseekharness.app.util;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;

/**
 * Global usable-address selection: every usable unicast address on every up,
 * non-loopback interface is a candidate — Wi-Fi, VPN mesh, Ethernet, cellular
 * and hotspot, usable IPv4 and IPv6 alike. Nothing is inferred from interface
 * names and no DNS lookup is ever triggered: only numeric literals are
 * accepted, loopback and multicast/unspecified/link-local addresses are not.
 */
public final class LanAddressPolicy {
  private LanAddressPolicy() {}

  /** Interface-name hints select an address to display; they do not prove remote reachability. */
  public record Candidate(
      String interfaceName, String address, boolean up, boolean loopback, boolean pointToPoint) {}

  public enum Failure {
    NONE,
    PERMISSION,
    INTERFACES
  }

  /** Usable addresses plus the owning interface entries used for per-interface policy. */
  public record Discovery(List<String> addresses, List<Candidate> entries, Failure failure) {
    public Discovery {
      addresses = List.copyOf(addresses);
      entries = List.copyOf(entries);
    }
  }

  static int priority(String name) {
    if (name == null) return 1;
    name = name.toLowerCase(java.util.Locale.ROOT);
    if (name.startsWith("wlan") || name.startsWith("wifi")) return 2;
    return 1;
  }

  public static String choose(Iterable<Candidate> candidates) {
    List<String> addresses = discover(candidates).addresses();
    return addresses.isEmpty() ? null : addresses.get(0);
  }

  public static Discovery discover(Iterable<Candidate> candidates) {
    List<Candidate> usable = new ArrayList<>();
    if (candidates != null) {
      for (Candidate candidate : candidates) {
        if (candidate == null
            || !candidate.up()
            || candidate.loopback()
            || candidate.address() == null
            || !(usableIpv4(candidate.address()) || usableIpv6(candidate.address()))) continue;
        usable.add(candidate);
      }
    }
    usable.sort(
        java.util.Comparator.comparingInt((Candidate c) -> priority(c.interfaceName()))
            .reversed()
            .thenComparing(
                c -> c.interfaceName() == null ? "" : c.interfaceName())
            .thenComparing(Candidate::address));
    List<String> addresses = new ArrayList<>();
    List<Candidate> entries = new ArrayList<>();
    for (Candidate candidate : usable) {
      if (addresses.contains(candidate.address())) continue;
      addresses.add(candidate.address());
      entries.add(candidate);
    }
    return new Discovery(addresses, entries, Failure.NONE);
  }

  /** Preserve discovery failures so UI can distinguish a denied read from no address. */
  public static Discovery currentDiscovery() {
    try {
      List<Candidate> candidates = new ArrayList<>();
      var interfaces = NetworkInterface.getNetworkInterfaces();
      if (interfaces == null) return new Discovery(List.of(), List.of(), Failure.INTERFACES);
      while (interfaces.hasMoreElements()) {
        var network = interfaces.nextElement();
        boolean up = network.isUp(),
            loopback = network.isLoopback(),
            pointToPoint = network.isPointToPoint();
        var addresses = network.getInetAddresses();
        while (addresses.hasMoreElements()) {
          var address = addresses.nextElement();
          if (address instanceof Inet4Address || address instanceof Inet6Address)
            candidates.add(
                new Candidate(
                    network.getName(), address.getHostAddress(), up, loopback, pointToPoint));
        }
      }
      return discover(candidates);
    } catch (SecurityException denied) {
      return new Discovery(List.of(), List.of(), Failure.PERMISSION);
    } catch (java.net.SocketException unavailable) {
      return new Discovery(List.of(), List.of(), Failure.INTERFACES);
    }
  }

  /** Bracket an IPv6 literal for URLs and Host headers; IPv4 passes through. */
  public static String bracket(String ip) {
    return ip != null && ip.indexOf(':') >= 0 ? "[" + ip + "]" : ip;
  }

  /** Any numeric IPv4/IPv6 literal (including loopback): no names, no DNS, no zones. */
  public static boolean numericIpLiteral(String address) {
    if (address == null || address.isEmpty() || !address.equals(address.trim())) return false;
    if (address.indexOf(':') >= 0) return parseIpv6(address) != null;
    return v4bytes(address) != null;
  }

  /** Usable unicast IPv4: not loopback, multicast, unspecified or broadcast. */
  public static boolean usableIpv4(String address) {
    int[] bytes = v4bytes(address);
    if (bytes == null) return false;
    if (bytes[0] == 127) return false;
    if (bytes[0] == 0 && bytes[1] == 0 && bytes[2] == 0 && bytes[3] == 0) return false;
    if (bytes[0] >= 224 && bytes[0] <= 239) return false;
    if (bytes[0] == 255 && bytes[1] == 255 && bytes[2] == 255 && bytes[3] == 255) return false;
    return true;
  }

  private static int[] v4bytes(String address) {
    if (address == null || address.isEmpty() || !address.equals(address.trim())) return null;
    String[] parts = address.split("\\.", -1);
    if (parts.length != 4) return null;
    int[] bytes = new int[4];
    for (int i = 0; i < parts.length; i++) {
      if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return null;
      try {
        bytes[i] = Integer.parseInt(parts[i]);
      } catch (NumberFormatException bad) {
        return null;
      }
      if (bytes[i] > 255) return null;
    }
    return bytes;
  }

  /**
   * Usable unicast IPv6: global unicast ({@code 2000::/3}) or unique local
   * ({@code fc00::/7}). Loopback, unspecified, link-local (zone ids would
   * break Host matching and URLs), multicast and v4-mapped addresses are not
   * usable listeners.
   */
  public static boolean usableIpv6(String address) {
    byte[] bytes = parseIpv6(address);
    if (bytes == null) return false;
    boolean allZero = true, loopback = true;
    for (int i = 0; i < 16; i++) if (bytes[i] != 0) allZero = false;
    for (int i = 0; i < 15; i++) if (bytes[i] != 0) loopback = false;
    if (allZero || (loopback && bytes[15] == 1)) return false;
    if ((bytes[0] & 0xff) == 0xff) return false;
    if (bytes[0] == (byte) 0xfe && (bytes[1] & 0xc0) == 0x80) return false;
    boolean mapped = true;
    for (int i = 0; i < 10; i++) if (bytes[i] != 0) mapped = false;
    if (mapped && bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff) return false;
    int first = bytes[0] & 0xff;
    return (first & 0xe0) == 0x20 || (first & 0xfe) == 0xfc;
  }

  /** Strict IPv6 literal parse without any DNS lookup; null when malformed. */
  static byte[] parseIpv6(String address) {
    if (address == null
        || address.isEmpty()
        || !address.equals(address.trim())
        || address.indexOf('%') >= 0
        || address.indexOf(':') < 0
        || !address.matches("[0-9a-fA-F:]+")) return null;
    String[] halves = address.split("::", -1);
    if (halves.length > 2) return null;
    java.util.List<String> groups = new java.util.ArrayList<>();
    if (halves.length == 1) {
      String[] full = halves[0].split(":", -1);
      if (full.length != 8) return null;
      for (String group : full) groups.add(group);
    } else {
      if ((!halves[0].isEmpty() && halves[0].endsWith(":"))
          || (!halves[1].isEmpty() && halves[1].startsWith(":"))) return null;
      String[] left = halves[0].isEmpty() ? new String[0] : halves[0].split(":", -1);
      String[] right = halves[1].isEmpty() ? new String[0] : halves[1].split(":", -1);
      if (left.length + right.length > 7) return null;
      for (String group : left) groups.add(group);
      int missing = 8 - left.length - right.length;
      if (missing < 1) return null;
      for (int i = 0; i < missing; i++) groups.add("0");
      for (String group : right) groups.add(group);
    }
    if (groups.size() != 8) return null;
    byte[] out = new byte[16];
    try {
      for (int i = 0; i < 8; i++) {
        String group = groups.get(i);
        if (group.isEmpty() || group.length() > 4) return null;
        int value = Integer.parseInt(group, 16);
        out[2 * i] = (byte) (value >> 8);
        out[2 * i + 1] = (byte) value;
      }
    } catch (NumberFormatException bad) {
      return null;
    }
    return out;
  }
}
