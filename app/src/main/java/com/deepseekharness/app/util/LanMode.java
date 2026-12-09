package com.deepseekharness.app.util;

/**
 * Per-interface LAN serving mode. The global policy ({@code lan_policy}) is
 * {@link #PASSWORD} by default and never {@link #INHERIT}; per-interface
 * exceptions additionally allow {@link #INHERIT} (follow the global policy,
 * including open when expressly chosen) and {@link #OFF} (do not bind or
 * serve that interface at all).
 */
public enum LanMode {
  OFF,
  PASSWORD,
  OPEN,
  INHERIT;

  /** Global policy parse: anything but an explicit open stays password-gated. */
  public static LanMode parseGlobal(String raw) {
    if (raw != null && raw.trim().equalsIgnoreCase("open")) return OPEN;
    return PASSWORD;
  }

  /**
   * Exception parse: missing means inherit, garbage means deny. A stored
   * value from a newer version that this code does not understand must fail
   * closed, never inherit a permissive global.
   */
  public static LanMode parseException(String raw) {
    if (raw == null) return INHERIT;
    String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
    switch (value) {
      case "inherit":
        return INHERIT;
      case "password":
        return PASSWORD;
      case "open":
        return OPEN;
      case "off":
        return OFF;
      default:
        return OFF;
    }
  }

  /** INHERIT follows the global policy; anything else wins. Null global denies. */
  public LanMode resolve(LanMode global) {
    if (this != INHERIT) return this;
    if (global == null || global == INHERIT) return OFF;
    return global;
  }

  /** Only password-gated and passwordless modes serve; OFF/INHERIT never bind. */
  public boolean serves() {
    return this == PASSWORD || this == OPEN;
  }
}
