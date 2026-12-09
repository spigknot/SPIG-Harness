package com.deepseekharness.app.util;

/**
 * Process-lifetime refusal counters keyed by failure reason (e.g.
 * {@code PROXY_BUSY}, {@code BAD_REQUEST}). Counts only — never requests,
 * addresses, tokens or bodies — so the snapshot is safe for logs and tests.
 * Dispatch-lane refusals are counted separately in {@link SocketDispatch}.
 */
public final class LanRefusalCounters {
  private LanRefusalCounters() {}

  private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>
      COUNTS = new java.util.concurrent.ConcurrentHashMap<>();

  /** Record one refusal for a reason name; nulls are ignored. */
  public static void count(String reason) {
    if (reason == null) return;
    COUNTS.computeIfAbsent(reason, key -> new java.util.concurrent.atomic.AtomicLong())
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
