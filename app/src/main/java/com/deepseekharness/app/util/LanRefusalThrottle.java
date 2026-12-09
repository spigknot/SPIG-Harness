package com.deepseekharness.app.util;

/**
 * Debug-only refusal log gate: the first event per status/reason/branch emits
 * immediately with an exact, data-free line; repeats inside the window are
 * accumulated, never spammed; the window expiry reports the suppressed count.
 * Pure except for the injected clock, so the contract is unit-testable.
 */
public final class LanRefusalThrottle {
  private LanRefusalThrottle() {}

  /** Fixed logcat tag; the line format is pinned by tests and carries no request data. */
  public static final String TAG = "DSHA_LAN_REFUSAL";
  static final long WINDOW_MS = 5_000L;

  private static final class Window {
    long windowStart;
    long suppressed;
    long total;
  }

  private static final java.util.concurrent.ConcurrentHashMap<String, Window> WINDOWS =
      new java.util.concurrent.ConcurrentHashMap<>();

  static void resetForTests() {
    WINDOWS.clear();
  }

  /**
   * @return the line to emit, or null when the event is accumulated silently.
   *     Anything outside the closed allowlist never emits.
   */
  public static synchronized String evaluate(
      int status, String reason, String branch, long nowMs) {
    if (!LanRefusalCounters.allowed(status, reason, branch)) return null;
    String fingerprint = status + "_" + reason + "_" + branch;
    Window window = WINDOWS.computeIfAbsent(fingerprint, missing -> new Window());
    window.total++;
    if (nowMs - window.windowStart >= WINDOW_MS) {
      String line =
          "status="
              + status
              + " reason="
              + reason
              + " branch="
              + branch
              + " total="
              + window.total
              + " suppressed="
              + window.suppressed;
      window.windowStart = nowMs;
      window.suppressed = 0;
      return line;
    }
    window.suppressed++;
    return null;
  }
}
