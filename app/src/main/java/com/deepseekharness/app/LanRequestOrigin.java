package com.deepseekharness.app;

import java.util.List;

/**
 * Check browser authority before rewriting headers to the loopback backend.
 *
 * <p>By default the Host must be exactly the numeric address (IPv4 plain,
 * IPv6 in brackets) and port of the socket that accepted the connection.
 * Hostnames — including VPN MagicDNS names — never pass <em>unless</em> the
 * operator expressly allowlisted them for the accepting socket's interface:
 * matching is strict (case-insensitive, single optional trailing dot, no
 * wildcards), the port must still match, and no DNS resolution is ever
 * consulted while checking. A presented Host is never learned or trusted.
 */
public final class LanRequestOrigin {
  private LanRequestOrigin() {}

  static boolean allowed(
      List<String> hosts,
      List<String> origins,
      List<String> sites,
      String localAddress,
      int localPort,
      boolean websocket) {
    return allowed(hosts, origins, sites, localAddress, localPort, websocket, null);
  }

  /**
   * @param allowedNames operator-configured hostnames valid for the accepting
   *     socket's interface (raw or normalized); empty means numeric-only.
   */
  static boolean allowed(
      List<String> hosts,
      List<String> origins,
      List<String> sites,
      String localAddress,
      int localPort,
      boolean websocket,
      List<String> allowedNames) {
    if (hosts.size() != 1
        || origins.size() > 1
        || sites.size() > 1
        || localAddress == null
        || !com.deepseekharness.app.util.LanAddressPolicy.numericIpLiteral(localAddress)
        || localPort < 1
        || localPort > 65535) return false;
    String accepted = acceptedHost(hosts.get(0), localAddress, localPort, allowedNames);
    if (accepted == null) return false;
    if (!sites.isEmpty()
        && !sites.get(0).equalsIgnoreCase("same-origin")
        && !sites.get(0).equalsIgnoreCase("none")) return false;
    if (origins.isEmpty()) return !websocket;
    return ("http://" + accepted).equals(origins.get(0));
  }

  /**
   * Return the exact Host value to match the Origin against, or null. Numeric
   * literals must equal the socket address (bracketed for IPv6); names must
   * exactly equal an allowlisted entry and still carry the socket's port.
   */
  private static String acceptedHost(
      String host, String localAddress, int localPort, List<String> allowedNames) {
    if (host == null || host.isEmpty()) return null;
    String expectedNumeric =
        com.deepseekharness.app.util.LanAddressPolicy.bracket(localAddress) + ":" + localPort;
    if (expectedNumeric.equals(host)) return host;
    // Name path: split host:port without touching DNS. Bracketed names and
    // embedded colons are rejected; IPv6 literals belong to the numeric path.
    if (host.indexOf('[') >= 0 || host.indexOf(':') != host.lastIndexOf(':')) return null;
    int colon = host.lastIndexOf(':');
    if (colon <= 0) return null;
    String name = host.substring(0, colon);
    String port = host.substring(colon + 1);
    if (!port.equals(String.valueOf(localPort))) return null;
    String normalized = normalizeHostname(name);
    if (normalized == null || allowedNames == null) return null;
    for (String allowed : allowedNames) {
      if (allowed != null && normalized.equals(normalizeHostname(allowed))) return host;
    }
    return null;
  }

  /**
   * Strict hostname normalization for comparison only — never resolution.
   * Lowercase, single optional trailing dot, ASCII letters/digits/hyphens
   * with no leading or trailing hyphen per label, no wildcards, no
   * underscores, no whitespace, at most 253 characters. Returns null when the
   * value is not a syntactically valid DNS name.
   */
  public static String normalizeHostname(String name) {
    if (name == null || name.isEmpty()) return null;
    String lower = name.toLowerCase(java.util.Locale.ROOT);
    if (lower.length() > 253) return null;
    if (lower.endsWith(".")) lower = lower.substring(0, lower.length() - 1);
    if (lower.isEmpty()) return null;
    String[] labels = lower.split("\\.", -1);
    for (String label : labels) {
      if (label.isEmpty()
          || label.length() > 63
          || !label.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?")) return null;
    }
    return lower;
  }
}
