package com.deepseekharness.app.util;

/**
 * LAN cookie header values, Android-free so they stay unit-testable.
 *
 * <p>Two cookies, two lifetimes:
 * <ul>
 *   <li>session ({@code dsha_lan}): authorizes requests, always bounded by
 *       the current dsh generation server-side. Without the host opt-in
 *       ({@code lan_remember_devices}) it is a browser-session cookie;
 *       with the opt-in it carries {@code Max-Age=43200} (12h).</li>
 *   <li>pair ({@code dsha_pair}): only issued with the opt-in, alongside the
 *       session cookie. It never authorizes a request; it is exchanged for a
 *       fresh session cookie, which is how the device stays paired for 90
 *       days across dsh restarts.</li>
 * </ul>
 */
public final class LanCookieHeader {
  /** 12h session cookie lifetime with the opt-in; the generation boundary still caps it. */
  public static final String REMEMBER_MAX_AGE = "43200";

  private LanCookieHeader() {}

  /**
   * Build the {@code Set-Cookie} value for a LAN session credential. Returns
   * an empty string for an absent or malformed credential (fail-closed: the
   * caller must not emit a cookie at all then).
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

  /**
   * Build the {@code Set-Cookie} value for a remembered-device credential
   * ({@code id.secret}). Returns an empty string for a malformed presented
   * value so the caller skips the pair cookie instead of emitting garbage.
   */
  public static String pair(String name, String presented) {
    if (name == null || name.isEmpty() || presented == null) return "";
    int dot = presented.indexOf('.');
    if (dot <= 0 || dot != presented.lastIndexOf('.')) return "";
    return name
        + "="
        + presented
        + "; Path=/; Max-Age="
        + LanDevicePairing.PAIR_COOKIE_MAX_AGE
        + "; HttpOnly; SameSite=Strict";
  }
}
