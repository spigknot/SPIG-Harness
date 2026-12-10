package com.deepseekharness.app.util;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Suggestion-only Tailscale self-names: probing never touches the Host
 * allowlist, prefs or serving runs. Results are cached per interface+IP with a
 * limited TTL; a swap or rename invalidates (a late result for a stale pair is
 * dropped, never reapplied). Adoption stays an explicit operator tap in the
 * manual hostname editor.
 */
public final class LanTailnetSuggester {
  private LanTailnetSuggester() {}

  /** Limited lifetime of a cached suggestion; swaps re-probe through misses. */
  static final long TTL_MS = 5 * 60 * 1000L;

  static final class Entry {
    final String ip;
    final List<String> names;
    final long expiresAt;

    Entry(String ip, List<String> names, long expiresAt) {
      this.ip = ip;
      this.names = names;
      this.expiresAt = expiresAt;
    }
  }

  private static final ConcurrentHashMap<String, Entry> CACHE = new ConcurrentHashMap<>();

  static void resetForTests() {
    CACHE.clear();
  }

  /**
   * Blocking probe for one address: PTR plus forward-A confirmation, bounded
   * by the timeout. Returns fresh names (possibly empty). No side effects.
   */
  public static List<String> probe(
      String ip,
      List<InetSocketAddress> dnsServers,
      List<String> suffixes,
      int timeoutMs,
      LanDns.DatagramBinder binder) {
    if (ip == null || dnsServers == null || dnsServers.isEmpty()) return List.of();
    Map<String, List<String>> resolved =
        LanDns.resolveAll(List.of(ip), dnsServers, suffixes, timeoutMs, binder);
    List<String> names = resolved.get(ip);
    return names == null ? List.of() : names;
  }

  /** Cached fresh names for an interface+IP pair, or empty when absent/stale/moved. */
  public static List<String> peek(String ifName, String ip, long nowMs) {
    if (ifName == null || ip == null) return List.of();
    Entry entry = CACHE.get(ifName);
    if (entry == null || !ip.equals(entry.ip) || nowMs >= entry.expiresAt) return List.of();
    return entry.names;
  }

  /**
   * Record a probed result only if the pair is still current: a delayed
   * answer for a swapped-away address is dropped, never reapplied. Returns
   * true when stored.
   */
  public static boolean adopt(
      String ifName,
      String ip,
      List<String> names,
      long nowMs,
      java.util.Collection<String> currentIps) {
    if (ifName == null || ip == null || names == null || currentIps == null) return false;
    if (!currentIps.contains(ip)) return false;
    CACHE.put(
        ifName,
        new Entry(
            ip,
            Collections.unmodifiableList(new java.util.ArrayList<>(names)),
            nowMs + TTL_MS));
    return true;
  }

  /** Drop suggestions for interfaces that no longer exist. */
  public static void prune(Set<String> liveIfNames) {
    if (liveIfNames == null) {
      CACHE.clear();
      return;
    }
    CACHE.keySet().retainAll(liveIfNames);
  }
}
