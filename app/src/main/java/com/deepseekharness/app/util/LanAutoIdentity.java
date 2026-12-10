package com.deepseekharness.app.util;

/**
 * Explicit operator approval of one Tailscale self-name pair for automatic
 * application: the exact short+FQDN of this node plus, when configured, the
 * expected local IP. Only a live forward-confirmed match of that exact pair
 * against a currently held address may auto-apply it — unknown PTR/A output
 * never does. Approvals are stored separately from manual hostnames and never
 * merged indistinguishably.
 */
public final class LanAutoIdentity {
  private LanAutoIdentity() {}

  /** An approved identity: exact pair, optionally pinned to one local IP. */
  public record Approval(String ifName, String fqdn, String shortName, String expectedIp) {}

  /**
   * Validate and normalize an approval. The short name must be the FQDN's
   * own first label (or the whole FQDN); the expected IP, when present, must
   * be a usable unicast IPv4 literal. Returns null for anything else.
   */
  public static Approval approve(String ifName, String fqdn, String shortName, String expectedIp) {
    if (ifName == null || ifName.isEmpty()) return null;
    String cleanFqdn =
        com.deepseekharness.app.LanRequestOrigin.normalizeHostname(
            fqdn == null ? null : fqdn.trim());
    String cleanShort =
        com.deepseekharness.app.LanRequestOrigin.normalizeHostname(
            shortName == null ? null : shortName.trim());
    if (cleanFqdn == null || cleanShort == null) return null;
    if (!cleanFqdn.equals(cleanShort) && !cleanFqdn.startsWith(cleanShort + ".")) return null;
    if (cleanFqdn.equals(cleanShort)) {
      // A bare short name carries no domain to confirm against.
      if (cleanFqdn.indexOf('.') < 0) return null;
    } else {
      String rest = cleanFqdn.substring(cleanShort.length() + 1);
      if (rest.isEmpty() || rest.indexOf('.') < 0) return null;
    }
    String cleanIp = null;
    if (expectedIp != null && !expectedIp.trim().isEmpty()) {
      cleanIp = expectedIp.trim();
      if (!LanAddressPolicy.usableIpv4(cleanIp)) return null;
    }
    return new Approval(ifName, cleanFqdn, cleanShort, cleanIp);
  }

  /**
   * Whether a live confirmation matches the approval: the exact approved FQDN
   * and, when pinned, the exact expected IP. The confirmed address must always
   * be one the device currently holds (callers only ever confirm held ones).
   */
  public static boolean matches(Approval approval, String confirmedFqdn, String confirmedIp) {
    if (approval == null || confirmedFqdn == null || confirmedIp == null) return false;
    if (!LanAddressPolicy.usableIpv4(confirmedIp)) return false;
    String normalized =
        com.deepseekharness.app.LanRequestOrigin.normalizeHostname(confirmedFqdn.trim());
    if (normalized == null || !normalized.equals(approval.fqdn())) return false;
    return approval.expectedIp() == null || approval.expectedIp().equals(confirmedIp);
  }

  /**
   * Live verification for one VPN interface: resolve each held 100.64/10
   * address through the given DNS and keep only the exact approved pair when
   * it confirms back. Returns ip -&gt; [fqdn, short]. No side effects;
   * unknown PTR/A output never yields an entry.
   */
  public static java.util.Map<String, java.util.List<String>> verifyAll(
      java.util.Map<String, Approval> approvals,
      java.util.List<LanAddressPolicy.Candidate> usable,
      String vpnIfName,
      java.util.List<java.net.InetSocketAddress> dnsServers,
      java.util.List<String> suffixes,
      int timeoutMs,
      LanDns.DatagramBinder binder) {
    java.util.Map<String, java.util.List<String>> out = new java.util.LinkedHashMap<>();
    if (approvals == null || approvals.isEmpty() || usable == null || vpnIfName == null) return out;
    Approval approval = approvals.get(vpnIfName);
    if (approval == null || dnsServers == null || dnsServers.isEmpty()) return out;
    java.util.List<String> ips = LanTailscaleNames.candidates(usable, vpnIfName);
    if (ips.isEmpty()) return out;
    java.util.Map<String, java.util.List<String>> resolved =
        LanDns.resolveAll(ips, dnsServers, suffixes, timeoutMs, binder);
    for (java.util.Map.Entry<String, java.util.List<String>> entry : resolved.entrySet()) {
      String ip = entry.getKey();
      if (entry.getValue() == null) continue;
      for (String name : entry.getValue()) {
        if (matches(approval, name, ip)) {
          out.put(
              ip,
              java.util.Collections.unmodifiableList(
                  java.util.Arrays.asList(approval.fqdn(), approval.shortName())));
          break;
        }
      }
    }
    return out;
  }

  /** Persisted form: one {@code ifname=fqdn,short[,ip]} line per approval. */
  public static String serialize(java.util.Map<String, Approval> table) {
    StringBuilder out = new StringBuilder();
    if (table == null) return "";
    for (java.util.Map.Entry<String, Approval> entry : table.entrySet()) {
      Approval approval = entry.getValue();
      if (approval == null
          || approval.ifName() == null
          || approval.ifName().isEmpty()
          || approval.fqdn() == null
          || approval.shortName() == null) continue;
      if (out.length() > 0) out.append('\n');
      out.append(approval.ifName())
          .append('=')
          .append(approval.fqdn())
          .append(',')
          .append(approval.shortName());
      if (approval.expectedIp() != null) out.append(',').append(approval.expectedIp());
    }
    return out.toString();
  }

  /** Parse the persisted form; malformed lines are dropped, never guessed. */
  public static java.util.Map<String, Approval> parse(String raw) {
    java.util.Map<String, Approval> out = new java.util.LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) return out;
    for (String line : raw.split("\n")) {
      int eq = line.indexOf('=');
      if (eq <= 0) continue;
      String ifName = line.substring(0, eq).trim();
      String[] parts = line.substring(eq + 1).split(",", -1);
      if (parts.length < 2 || parts.length > 3) continue;
      Approval approval =
          approve(
              ifName,
              parts[0].trim(),
              parts[1].trim(),
              parts.length == 3 ? parts[2].trim() : null);
      if (approval != null) out.put(approval.ifName(), approval);
    }
    return out;
  }
}
