package com.deepseekharness.app.util;

/**
 * Automatic Tailscale self-name scope: which local addresses may be resolved,
 * how a short name is derived from a verified tail suffix, and how automatic
 * names union under operator-configured ones. No DNS here and no network
 * anywhere near the request path; resolution itself lives in {@link LanDns}
 * and only ever runs off the serving threads.
 */
public final class LanTailscaleNames {
  private LanTailscaleNames() {}

  /** Display state of one suggested name: authorized only when persisted and serving. */
  public enum NameState {
    AUTHORIZED,
    PENDING,
    SAVED_IDLE,
    FRESH
  }

  /**
   * Classify a suggested name against the persisted manual table, the current
   * field text and whether the interface actually serves. A name merely typed
   * or tapped into the field is pending, never authorized; a persisted name on
   * a non-serving interface is saved but idle.
   */
  public static NameState classify(
      String candidate,
      java.util.Collection<String> persisted,
      java.util.Collection<String> field,
      boolean serving) {
    String normalized =
        com.deepseekharness.app.LanRequestOrigin.normalizeHostname(
            candidate == null ? null : candidate.trim());
    if (normalized == null) return NameState.FRESH;
    if (containsNormalized(persisted, normalized))
      return serving ? NameState.AUTHORIZED : NameState.SAVED_IDLE;
    if (containsNormalized(field, normalized)) return NameState.PENDING;
    return NameState.FRESH;
  }

  private static boolean containsNormalized(
      java.util.Collection<String> names, String normalized) {
    if (names == null) return false;
    for (String name : names) {
      if (name == null) continue;
      if (normalized.equals(
          com.deepseekharness.app.LanRequestOrigin.normalizeHostname(name.trim()))) return true;
    }
    return false;
  }

  /**
   * Local addresses eligible for self-name resolution: usable unicast IPv4 in
   * 100.64/10 on the verified VPN interface only. Carrier CGNAT, Wi-Fi, IPv6,
   * loopback and down interfaces never qualify.
   */
  public static java.util.List<String> candidates(
      java.util.List<LanAddressPolicy.Candidate> entries, String vpnInterface) {
    java.util.List<String> out = new java.util.ArrayList<>();
    if (entries == null || vpnInterface == null || vpnInterface.isEmpty()) return out;
    for (LanAddressPolicy.Candidate candidate : entries) {
      if (candidate == null
          || !candidate.up()
          || candidate.loopback()
          || candidate.address() == null
          || !vpnInterface.equals(candidate.interfaceName())
          || !LanAddressPolicy.usableIpv4(candidate.address())
          || !inTailscaleRange(candidate.address())
          || out.contains(candidate.address())) continue;
      out.add(candidate.address());
    }
    return out;
  }

  static boolean inTailscaleRange(String address) {
    int[] bytes = v4bytes(address);
    return bytes != null && bytes[0] == 100 && (bytes[1] & 0xc0) == 0x40;
  }

  private static int[] v4bytes(String address) {
    if (address == null) return null;
    String[] parts = address.split("\\.", -1);
    if (parts.length != 4) return null;
    int[] bytes = new int[4];
    for (int i = 0; i < 4; i++) {
      try {
        bytes[i] = Integer.parseInt(parts[i]);
      } catch (NumberFormatException bad) {
        return null;
      }
      if (bytes[i] < 0 || bytes[i] > 255) return null;
    }
    return bytes;
  }

  /**
   * Short machine name from a forward-confirmed FQDN, only by stripping a
   * verified VPN suffix (e.g. {@code tailnet.ts.net}). Anything else — unknown
   * suffix, wildcards, garbage — yields no short form.
   */
  public static String shortFromFqdn(String fqdn, java.util.List<String> suffixes) {
    String normalized = com.deepseekharness.app.LanRequestOrigin.normalizeHostname(fqdn);
    if (normalized == null || suffixes == null) return null;
    for (String suffix : suffixes) {
      String clean =
          com.deepseekharness.app.LanRequestOrigin.normalizeHostname(
              suffix == null ? null : suffix.trim());
      if (clean == null || clean.isEmpty()) continue;
      String dotted = "." + clean;
      if (normalized.endsWith(dotted) && normalized.length() > dotted.length()) {
        String first = normalized.substring(0, normalized.length() - dotted.length());
        if (first.indexOf('.') < 0
            && com.deepseekharness.app.LanRequestOrigin.normalizeHostname(first) != null)
          return first;
      }
    }
    return null;
  }

  /**
   * Union of the operator's manual names with automatically confirmed ones.
   * Manual entries keep their exact form and order; automatic names only fill
   * gaps (case-insensitively, trailing-dot-insensitively). Modes are resolved
   * elsewhere and never see this table.
   */
  public static java.util.List<String> union(
      java.util.List<String> manual, java.util.List<String> automatic) {
    java.util.List<String> out = new java.util.ArrayList<>();
    java.util.List<String> seen = new java.util.ArrayList<>();
    java.util.List<java.util.List<String>> both =
        java.util.Arrays.asList(
            manual == null ? java.util.Collections.emptyList() : manual,
            automatic == null ? java.util.Collections.emptyList() : automatic);
    for (java.util.List<String> table : both) {
      for (String name : table) {
        if (name == null) continue;
        String normalized = com.deepseekharness.app.LanRequestOrigin.normalizeHostname(name.trim());
        if (normalized == null || seen.contains(normalized)) continue;
        seen.add(normalized);
        out.add(name);
      }
    }
    return out;
  }
}
