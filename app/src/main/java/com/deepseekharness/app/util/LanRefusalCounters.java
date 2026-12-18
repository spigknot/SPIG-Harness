package com.deepseekharness.app.util;

/**
 * Process-lifetime refusal counters keyed by HTTP status, failure reason and
 * serving branch (e.g. {@code refused_503_PROXY_BUSY_stream} vs
 * {@code refused_503_PROXY_BUSY_handoff} vs {@code refused_400_BAD_REQUEST_refusal}),
 * so 400 (parse) vs 403 (origin/Host) vs 431 (size) and short vs long vs
 * handoff 503s never collapse into one bucket. Counts only — never requests,
 * addresses, tokens or bodies — so the snapshot is safe for logs and tests.
 * Keys outside the closed allowlist are dropped silently.
 */
public final class LanRefusalCounters {
  private LanRefusalCounters() {}

  private static final java.util.concurrent.ConcurrentHashMap<
          String, java.util.concurrent.atomic.AtomicLong>
      COUNTS = new java.util.concurrent.ConcurrentHashMap<>();

  /** Serving branch where a refusal can originate; unknown lanes are never logged. */
  public static final java.util.Set<String> BRANCHES =
      java.util.Collections.unmodifiableSet(
          new java.util.HashSet<>(
              java.util.Arrays.asList(
                  "accept", "read", "request", "stream", "handoff", "pump", "refusal")));

  /** Closed allowlist: 4xx/5xx statuses only, known reasons only, known branches only. */
  public static boolean allowed(int status, String reason, String branch) {
    if (status < 400 || status > 599 || reason == null || branch == null) return false;
    if (!BRANCHES.contains(branch)) return false;
    try {
      LanFailureResponse.Reason.valueOf(reason);
    } catch (IllegalArgumentException unknown) {
      return false;
    }
    return true;
  }

  static String key(int status, String reason, String branch) {
    return status + "_" + reason + "_" + branch;
  }

  /** Count one refusal; anything outside the allowlist is dropped silently. */
  public static void count(int status, String reason, String branch) {
    if (!allowed(status, reason, branch)) return;
    final String fingerprint = key(status, reason, branch);
    COUNTS
        .computeIfAbsent(fingerprint, missing -> new java.util.concurrent.atomic.AtomicLong())
        .incrementAndGet();
  }

  /** Immutable copy of the current counters, for diagnostics and tests. */
  public static java.util.Map<String, Long> snapshot() {
    java.util.Map<String, Long> copy = new java.util.TreeMap<>();
    for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicLong> entry :
        COUNTS.entrySet()) copy.put(entry.getKey(), entry.getValue().get());
    return java.util.Collections.unmodifiableMap(copy);
  }
}
