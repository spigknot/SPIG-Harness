package com.deepseekharness.app.util;

/**
 * First-run fork default: a genuinely fresh install serves LAN open on all
 * usable interfaces without a prior password, with an explicit opt-out. Any
 * sign of a previous decision or prior use fails closed to LEGACY_KEPT, so a
 * restrictive legacy install, a backup restore, or corrupted prefs are never
 * reinterpreted as authorization.
 */
public final class LanForkDefaults {
  private LanForkDefaults() {}

  public enum Decision {
    /** A scope marker already exists: never reinterpret, change nothing. */
    ALREADY_DECIDED,
    /** Prior config or prior use found: stay closed, record the marker only. */
    LEGACY_KEPT,
    /** Clean first run: apply the open fork default. */
    FRESH_APPLY
  }

  /**
   * @param markerPresent whether the fork scope marker was already recorded.
   * @param lanKeyPresent whether any LAN preference key exists (including an
   *     explicit master-off or an empty password slot: presence is a decision).
   * @param priorUse whether there is any other evidence of prior use
   *     (onboarding done, API key kept, custom workdir, updated or stale
   *     install): backups and corruption must fail closed, never authorize.
   */
  public static Decision decide(
      boolean markerPresent, boolean lanKeyPresent, boolean priorUse) {
    if (markerPresent) return Decision.ALREADY_DECIDED;
    if (lanKeyPresent) return Decision.LEGACY_KEPT;
    if (priorUse) return Decision.LEGACY_KEPT;
    return Decision.FRESH_APPLY;
  }
}
