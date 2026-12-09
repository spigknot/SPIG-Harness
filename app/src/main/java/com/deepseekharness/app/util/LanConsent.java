package com.deepseekharness.app.util;

/**
 * Versioned, non-importable LAN consent. The master switch alone never
 * enables the listener: an explicit activation must also have recorded the
 * current consent revision. A legacy install whose switch predates consent
 * stays closed until it is explicitly activated again; modern toggles and
 * restarts preserve a recorded revision untouched.
 */
public final class LanConsent {
  private LanConsent() {}

  /** Current consent revision recorded by an explicit activation. */
  public static final int CURRENT_REVISION = 1;

  /**
   * Effective enablement: the master switch on <em>and</em> exactly the
   * current revision recorded. Unknown revisions (older or newer) fail
   * closed so a scope change always needs a fresh explicit activation.
   */
  public static boolean effective(boolean masterOn, int recordedRevision) {
    return masterOn && recordedRevision == CURRENT_REVISION;
  }
}
