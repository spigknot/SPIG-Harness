package com.deepseekharness.app.util;

/**
 * LAN session cookie header value, Android-free so it stays unit-testable.
 *
 * <p>Two tiers, both bounded by the current dsh generation server-side:
 * <ul>
 *   <li>session (default): no {@code Max-Age}; the browser drops it when the
 *       browser session ends. Nothing is remembered on the device.</li>
 *   <li>remembered (explicit host opt-in {@code lan_remember_devices}):
 *       {@code Max-Age=43200} (12h). The device stays paired without a new
 *       password prompt until the generation ends, the listener stops, or the
 *       password/option changes.</li>
 * </ul>
 */
public final class LanCookieHeader {
  /** 12h remembered pairing lifetime; the generation boundary still caps it. */
  public static final String REMEMBER_MAX_AGE = "43200";

  private LanCookieHeader() {}

  /**
   * Build the {@code Set-Cookie} value for a LAN credential. Returns an empty
   * string for an absent or malformed credential (fail-closed: the caller must
   * not emit a cookie at all then).
   */
  public static String build(String name, String token, boolean persistent) {
    if (name == null
        || name.isEmpty()
        || token == null
        || !LanTokenState.valid(token)) return "";
    return name
        + "="
        + token
        + "; Path=/; "
        + (persistent ? "Max-Age=" + REMEMBER_MAX_AGE + "; " : "")
        + "HttpOnly; SameSite=Strict";
  }
}
