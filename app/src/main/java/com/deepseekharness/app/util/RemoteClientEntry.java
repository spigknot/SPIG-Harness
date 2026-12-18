package com.deepseekharness.app.util;

/**
 * Decisão de entrada da central cliente: pura, sem Android.
 *
 * <p>创建时只布置标签，不请求启动。恢复已在运行的本机会话属于可见性检查，
 * 与用户显式点击启动分开；两者仍通过 Main 的入口门禁。
 */
public final class RemoteClientEntry {
  private RemoteClientEntry() {}

  public enum Trigger {
    CREATE,
    LOCAL_TAP,
    REMOTE_SELECT
  }

  public enum Action {
    SHOW_CENTRAL,
    OPEN_MAIN
  }

  public static Action resolve(Trigger trigger) {
    if (trigger == Trigger.LOCAL_TAP) return Action.OPEN_MAIN;
    return Action.SHOW_CENTRAL;
  }
}
