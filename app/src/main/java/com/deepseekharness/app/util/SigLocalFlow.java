package com.deepseekharness.app.util;

/** 本机入口与已确认的重启分开；切页只观察或复用。 */
public final class SigLocalFlow {
  public enum Request {
    SELECT,
    START,
    RESTART
  }

  public enum Action {
    LANDING,
    OPEN,
    REUSE,
    WATCH,
    SUBMIT,
    SETTINGS
  }

  public static final long HALF_FADE_MS = 1000;

  private SigLocalFlow() {}

  public static Action decide(Request request, boolean ready, boolean starting, boolean blocked) {
    if (blocked) return Action.SETTINGS;
    if (starting) return Action.WATCH;
    if (request == Request.SELECT) return ready ? Action.OPEN : Action.LANDING;
    if (ready && request == Request.START) return Action.REUSE;
    return Action.SUBMIT;
  }

  public static boolean canOpen(
      boolean visible, boolean ready, boolean busy, long previous, long current) {
    return visible && ready && !busy && previous != current;
  }
}
