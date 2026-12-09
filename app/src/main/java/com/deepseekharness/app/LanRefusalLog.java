package com.deepseekharness.app;

/**
 * Local debug-only passive observation at the LAN refusal point: one logcat
 * line per status/reason/branch key at most every few seconds, with accumulated
 * counts. Reasons and branches pass a closed allowlist; the line carries only
 * the status, reason, branch and counters — never URLs, hosts, cookies,
 * bodies, tokens, stacks or IPs. Release builds never emit (single gate
 * below). No HTTP diagnostics, no broadcasts, no per-request recording, no
 * limit changes.
 */
public final class LanRefusalLog {
  private LanRefusalLog() {}

  /** Passive debug observation of one LAN refusal. No-op in release builds. */
  public static void record(int status, String reason, String branch) {
    if (!BuildConfig.DEBUG) return;
    String line =
        com.deepseekharness.app.util.LanRefusalThrottle.evaluate(
            status, reason, branch, System.currentTimeMillis());
    if (line != null) android.util.Log.i(com.deepseekharness.app.util.LanRefusalThrottle.TAG, line);
  }
}
