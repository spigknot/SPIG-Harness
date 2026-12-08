package com.deepseekharness.app.util;

/** The configured listening policy is separate from the actual authenticated Web port. */
public final class WebPortSettings {
  public static final String AUTO = "auto";
  public static final String FIXED = "fixed";

  private WebPortSettings() {}

  /**
   * Fixed 3080 is the local default. A legacy 3080, a missing value or an
   * unparseable value all resolve to fixed (the port reader defaults them to
   * {@code 3080}); only a legacy reserved port falls back to auto because it
   * can never be used as a fixed Web port. Explicit choices are respected.
   */
  public static String mode(String stored, String legacyPort) {
    if (AUTO.equals(stored) || FIXED.equals(stored)) return stored;
    if (stored != null) return AUTO;
    try {
      int port = Integer.parseInt(legacyPort == null ? "" : legacyPort.trim());
      if (WebPortPolicy.reserved(port)) return AUTO;
      return FIXED;
    } catch (NumberFormatException invalid) {
      return FIXED;
    }
  }

  public static String requireMode(String value) {
    if (!AUTO.equals(value) && !FIXED.equals(value))
      throw new IllegalArgumentException("WEB_PORT_MODE");
    return value;
  }

  public static int requested(String mode, int fixedPort) {
    requireMode(mode);
    if (AUTO.equals(mode)) return 0;
    if (fixedPort < 1 || fixedPort > 65535 || WebPortPolicy.reserved(fixedPort))
      throw new IllegalArgumentException("WEB_FIXED_PORT");
    return fixedPort;
  }

  public static int fixedImport(Object value) {
    if (!(value instanceof String)) throw new IllegalArgumentException("WEB_FIXED_PORT");
    try {
      return requested(FIXED, Integer.parseInt(((String) value).trim()));
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("WEB_FIXED_PORT", invalid);
    }
  }
}
