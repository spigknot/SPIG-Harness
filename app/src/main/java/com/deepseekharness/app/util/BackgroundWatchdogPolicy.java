package com.deepseekharness.app.util;

/**
 * Watchdog limitado com backoff (puro, sem Android).
 *
 * <p>Desligado por padrão e, quando desligado, NÃO há nenhuma recuperação automática: o keepalive
 * só monitora e notifica. Quando ligado, o restart continua passando pela única via upstream
 * ({@code canAutoRestart()} / {@code restartWebAutomatically()}), apenas com orçamento estreito:
 * 3 probes consecutivos antes de cada tentativa, backoff exponencial entre tentativas e teto de 5
 * restarts por geração; depois disso, falha repetida fica visível e exige ação manual. O orçamento
 * é por geração (start manual zera por definição) e só zera após saúde estável de 120s — um único
 * ping saudável em loop crash não limpa nada.
 */
public final class BackgroundWatchdogPolicy {
  private BackgroundWatchdogPolicy() {}

  /** Teto de restarts automáticos por geração (visível ao atingir). */
  public static final int MAX_RESTARTS = 5;

  /** Primeira janela de backoff; dobra por tentativa. */
  public static final long BASE_DELAY_MS = 30_000L;

  /** Teto da janela de backoff. */
  public static final long MAX_DELAY_MS = 480_000L;

  /** Probes UNAVAILABLE consecutivos antes de cada tentativa (igual ao legado). */
  public static final int PROBE_FAILS_BEFORE_RESTART = 3;

  /** Saúde contínua necessária para zerar o orçamento (mesma do RestartBudget). */
  public static final long STABLE_MS = RestartBudget.STABLE_MS;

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
  public static boolean isBlockedLocally(int effectiveAttempts) {
    return effectiveAttempts >= MAX_RESTARTS;
  }

  /**
   * Tentativas efetivas na geração atual: start manual (nova geração) zera por definição, sem
   * precisar de hook no serviço.
   */
  public static int effectiveAttempts(
      int storedAttempts, long attemptsGeneration, long currentGeneration) {
    if (storedAttempts <= 0) return 0;
    return attemptsGeneration == currentGeneration ? storedAttempts : 0;
  }

  /**
   * Orçamento pode ser zerado? Só após saúde contínua de {@link #STABLE_MS}; um único ping em loop
   * crash mantém o orçamento. {@code healthySinceMs} é o início da sequência saudável atual (0 =
   * sem sequência); relógio monotônico.
   */
  public static boolean shouldResetBudget(long healthySinceMs, long nowMs) {
    return healthySinceMs > 0 && nowMs >= healthySinceMs && nowMs - healthySinceMs >= STABLE_MS;
  }

  /**
   * Remanescente de start falho que merece UMA linha de diagnóstico (puro, sem Android).
   *
   * <p>Qualquer falha entre `runtime-tools` e a autenticação (throw no prepare, saída do node
   * pré-auth) deixa `currentRun` setado com `authUrl` vazio: o probe retorna UNCONFIGURED para
   * sempre e nenhum watchdog restarta (só UNCONFIGURED nunca é candidato). Auth vazia NUNCA é
   * prova de falha terminal e NUNCA autoriza aposentar o serviço (a guarda
   * `requiresRuntimeProtection` não é contornada): isto alimenta apenas um diagnóstico
   * deduplicado por geração. Aposentadoria continua exclusiva do stop confirmado. Nunca
   * atinge start saudável, start em andamento, stop manual, restore ou sessão não resolvida.
   */
  public static boolean shouldReportStalledStart(
      boolean authUrlEmpty,
      long generation,
      boolean starting,
      boolean stopping,
      boolean userStopped,
      boolean hasPreparing,
      boolean requiresProtection,
      boolean restoreChecking,
      boolean hasUnresolved) {
    if (!authUrlEmpty || generation <= 0) return false;
    if (starting || stopping || userStopped) return false;
    if (hasPreparing || restoreChecking || hasUnresolved) return false;
    return requiresProtection;
  }

  /** Estado do orçamento para UMA tentativa de boot (gate verde, sem probe). */
  public enum BootRetry {
    READY,
    WAIT,
    EXHAUSTED
  }

  /**
   * Boot pendente pode tentar agora? Mesmo orçamento compartilhado do watchdog (teto 5 por
   * geração + backoff), sem probe: vale para a tentativa inicial do worker e para o
   * re-drive do keepalive enquanto o ARM persistir. Nova geração zera por definição.
   */
  public static BootRetry bootRetry(
      int storedAttempts,
      long attemptsGeneration,
      long currentGeneration,
      long nowMs,
      long lastRestartAt) {
    int effective = effectiveAttempts(storedAttempts, attemptsGeneration, currentGeneration);
    if (isBlockedLocally(effective)) return BootRetry.EXHAUSTED;
    // Primeira tentativa do episódio é imediata (pós-reboot o uptime é pequeno; o backoff
    // existe para espaçar REPETIÇÕES, não a primeira tentativa).
    if (effective == 0) return BootRetry.READY;
    long effectiveLast = attemptsGeneration == currentGeneration ? Math.max(0, lastRestartAt) : 0;
    return nowMs - effectiveLast >= delayForAttempt(effective + 1)
        ? BootRetry.READY
        : BootRetry.WAIT;
  }

  /**
   * Pode tentar um restart automático agora?
   *
   * @param enabled opção persistente (default OFF; OFF nunca restarta)
   * @param probeFails falhas UNAVAILABLE consecutivas do probe atual
   * @param storedAttempts restarts já tentados (persistidos)
   * @param attemptsGeneration geração em que os attempts foram registrados
   * @param currentGeneration geração atual do controller
   * @param now relógio monotônico (elapsedRealtime)
   * @param lastRestartAt último restart automático (0 = nenhum nesta geração)
   * @param userStopped stop manual (inclusive corrida: checar antes e depois do probe)
   * @param stopping parada em andamento
   * @param restartBlocked bloqueio upstream (falha repetida)
   * @param generationMatches geração do probe ainda é a atual
   * @param restartCandidate probe classificou como candidato a restart (UNAVAILABLE)
   */
  public static boolean shouldRestart(
      boolean enabled,
      int probeFails,
      int storedAttempts,
      long attemptsGeneration,
      long currentGeneration,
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
    int attempts = effectiveAttempts(storedAttempts, attemptsGeneration, currentGeneration);
    if (isBlockedLocally(attempts)) return false;
    long effectiveLast =
        attemptsGeneration == currentGeneration ? Math.max(0, lastRestartAt) : 0;
    long required = delayForAttempt(attempts + 1);
    return now - effectiveLast >= required;
  }
}
