package com.deepseekharness.app.util;

/**
 * Rate-limit for repetitive diagnostic log lines: the first occurrence of a
 * key passes, repeats within the window are dropped. Bounded, thread-safe,
 * no I/O. Diagnostic lines only — never applied to auth or failure paths.
 */
public final class LanLogDedupe {
  private LanLogDedupe() {}

  private static final int MAX_KEYS = 128;
  private static final java.util.LinkedHashMap<String, Long> LAST =
      new java.util.LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> eldest) {
          return size() > MAX_KEYS;
        }
      };

  /** @param windowMs suppression window for repeats of the same key. */
  public static synchronized boolean shouldLog(String key, long nowMs, long windowMs) {
    if (key == null) return true;
    Long last = LAST.get(key);
    if (last != null && nowMs - last < windowMs) return false;
    LAST.put(key, nowMs);
    return true;
  }

  static synchronized void resetForTests() {
    LAST.clear();
  }
}
