package com.deepseekharness.app.util;

/**
 * Watchdog limitado com backoff (puro, sem Android).
 *
 * <p>Desligado por padrão. Quando desligado, o chamador mantém o caminho legado intacto. Quando
 * ligado, o restart continua passando pela única via upstream ({@code canAutoRestart()} /
 * {@code restartWebAutomatically()}), apenas com orçamento estreito: 3 probes consecutivos antes de
 * cada tentativa, backoff exponencial entre tentativas e teto de 5 restarts; depois disso, falha
 * repetida fica visível e exige ação manual (sem retry silencioso).
 */
public final class BackgroundWatchdogPolicy {
  private BackgroundWatchdogPolicy() {}

  /** Teto de restarts automáticos por ciclo (visível ao atingir). */
  public static final int MAX_RESTARTS = 5;

  /** Primeira janela de backoff; dobra por tentativa. */
  public static final long BASE_DELAY_MS = 30_000L;

  /** Teto da janela de backoff. */
  public static final long MAX_DELAY_MS = 480_000L;

  /** Probes UNAVAILABLE consecutivos antes de cada tentativa (igual ao legado). */
  public static final int PROBE_FAILS_BEFORE_RESTART = 3;

  /** Janela de backoff para a n-ésima tentativa (1-based); satura no teto. */
  public static long delayForAttempt(int attempt) {
    if (attempt < 1) return BASE_DELAY_MS;
    long delay = BASE_DELAY_MS;
    for (int i = 1; i < attempt; i++) {
      if (delay >= MAX_DELAY_MS) return MAX_DELAY_MS;
      if (delay > MAX_DELAY_MS / 2) return MAX_DELAY_MS;
      delay *= 2;
    }
    return Math.min(delay, MAX_DELAY_MS);
  }

  /** Orçamento local esgotado: falha repetida visível, sem mais auto restart. */
  public static boolean isBlockedLocally(int restartAttempts) {
    return restartAttempts >= MAX_RESTARTS;
  }

  /**
   * Pode tentar um restart automático agora?
   *
   * @param enabled opção persistente (default OFF)
   * @param probeFails falhas UNAVAILABLE consecutivas do probe atual
   * @param restartAttempts restarts já tentados neste ciclo
   * @param now relógio monotônico (elapsedRealtime)
   * @param lastRestartAt último restart submetido (0 = nenhum)
   * @param userStopped stop manual (inclusive corrida: checar antes e depois do probe)
   * @param stopping parada em andamento
   * @param restartBlocked bloqueio upstream (falha repetida)
   * @param generationMatches geração do probe ainda é a atual
   * @param restartCandidate probe classificou como candidato a restart (UNAVAILABLE)
   */
  public static boolean shouldRestart(
      boolean enabled,
      int probeFails,
      int restartAttempts,
      long now,
      long lastRestartAt,
      boolean userStopped,
      boolean stopping,
      boolean restartBlocked,
      boolean generationMatches,
      boolean restartCandidate) {
    if (!enabled) return false;
    if (userStopped || stopping || restartBlocked) return false;
    if (!generationMatches || !restartCandidate) return false;
    if (probeFails < PROBE_FAILS_BEFORE_RESTART) return false;
    if (isBlockedLocally(restartAttempts)) return false;
    long required = delayForAttempt(restartAttempts + 1);
    return now - lastRestartAt >= required;
  }
}
