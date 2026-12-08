package com.deepseekharness.app.util;

/**
 * Decisão de entrada da central cliente: pura, sem Android.
 *
 * <p>A central nunca abre o Main sozinha — nem em instalação limpa, nem sem
 * boas-vindas, nem com aba remota selecionada. Só o toque explícito no Local
 * encaminha ao portão upstream (Main: onboarding, manutenção, start).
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
