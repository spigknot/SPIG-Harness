package com.deepseekharness.app.util;

/**
 * Boot explícito do serviço local (puro, sem Android).
 *
 * <p>Boot tenta subir o foreground service sem abrir Activity; se o sistema aceitar o FGS, o
 * serviço conclui um start automático inicial pela via automática (honra stop sentinel, sem
 * Ticket, sem forçar Activity). Se o sistema negar (Android 12+ sem isenção), apenas ARMA
 * ({@code background_boot_armed_v1}) e a próxima abertura visível consome via gate normal. Não
 * condiciona a LAN/entryTarget/aba remota: boot explícito vale mesmo com central remota
 * selecionada (o launcher remoto simplesmente não solicita start local).
 */
public final class ServiceBootPolicy {
  private ServiceBootPolicy() {}

  /** Resultado da avaliação do broadcast de boot/upgrade. */
  public enum BootDecision {
    /** Nada a fazer (opção desligada, sem welcomed, upgrade ou ação irrelevante). */
    IGNORE,
    /** Tentar foreground service; se negado, persistir {@code armed=true} como fallback. */
    TRY_FOREGROUND,
    /** Direct-boot: prefs indisponíveis; não ler nem escrever, aguardar BOOT_COMPLETED. */
    DEFER_LOCKED,
  }

  /**
   * Decide o que fazer no receiver. {@code action} é a ação do Intent (pode ser nula).
   *
   * @param startOnBootEnabled opção persistente (default OFF)
   * @param welcomed onboarding concluído
   */
  public static BootDecision decide(String action, boolean startOnBootEnabled, boolean welcomed) {
    if (action == null) return BootDecision.IGNORE;
    if ("android.intent.action.LOCKED_BOOT_COMPLETED".equals(action))
      return BootDecision.DEFER_LOCKED;
    if (!startOnBootEnabled || !welcomed) return BootDecision.IGNORE;
    if ("android.intent.action.BOOT_COMPLETED".equals(action)) return BootDecision.TRY_FOREGROUND;
    // MY_PACKAGE_REPLACED e qualquer outra ação: upgrade vai para manutenção primeiro.
    return BootDecision.IGNORE;
  }

  /**
   * O ARM pode ser consumido na próxima Activity visível?
   *
   * @param enabled opção de boot ainda ligada
   * @param welcomed onboarding concluído
   * @param armed ARM pendente de um BOOT_COMPLETED anterior
   * @param userStopped stop manual (nunca ressuscitar)
   * @param stopping parada em andamento (corrida)
   * @param restartBlocked falha repetida (visível, exige ação manual)
   * @param restoreChecking核对原 sessão em andamento
   * @param hasUnresolvedSession sessão anterior sem conclusão
   * @param environmentReady ambiente pronto (manutenção concluída)
   * @param alreadyActive runtime já ativo/iniciando/preparando (visível venceu a corrida)
   * @param autoRestartAllowed {@code canAutoRestart()} (sentinel/recovery/unknown bloqueiam auto)
   */
  public static boolean shouldConsumeArm(
      boolean enabled,
      boolean welcomed,
      boolean armed,
      boolean userStopped,
      boolean stopping,
      boolean restartBlocked,
      boolean restoreChecking,
      boolean hasUnresolvedSession,
      boolean environmentReady,
      boolean alreadyActive,
      boolean autoRestartAllowed) {
    return consumeDecision(
            enabled,
            welcomed,
            armed,
            userStopped,
            stopping,
            restartBlocked,
            restoreChecking,
            hasUnresolvedSession,
            environmentReady,
            alreadyActive,
            autoRestartAllowed)
        == ConsumeDecision.CONSUME_AND_START;
  }

  /** Decisão de consumo do ARM na próxima abertura visível (puro, sem Android). */
  public enum ConsumeDecision {
    /** Nada pendente; mantém estado. */
    KEEP_ARMED,
    /** Stop manual/bloqueio/opt-out/runtime já ativo: limpa o ARM sem iniciar. */
    CLEAR_WITHOUT_START,
    /** Gate livre: limpa o ARM e inicia via caminho visível normal. */
    CONSUME_AND_START,
  }

  public static ConsumeDecision consumeDecision(
      boolean enabled,
      boolean welcomed,
      boolean armed,
      boolean userStopped,
      boolean stopping,
      boolean restartBlocked,
      boolean restoreChecking,
      boolean hasUnresolvedSession,
      boolean environmentReady,
      boolean alreadyActive,
      boolean autoRestartAllowed) {
    if (!armed) return ConsumeDecision.KEEP_ARMED;
    if (!enabled || !welcomed) return ConsumeDecision.CLEAR_WITHOUT_START;
    if (userStopped || stopping || restartBlocked) return ConsumeDecision.CLEAR_WITHOUT_START;
    // Sentinel (persiste reboot), recovery pendente ou sessão desconhecida: nunca ressuscitar
    // automaticamente; o próximo boot re-arma se o opt-in continuar. Via manual (ticket) o
    // usuário ainda pode iniciar e limpar o sentinel pelo caminho explícito.
    if (!autoRestartAllowed) return ConsumeDecision.CLEAR_WITHOUT_START;
    if (alreadyActive) return ConsumeDecision.CLEAR_WITHOUT_START;
    if (restoreChecking || hasUnresolvedSession || !environmentReady)
      return ConsumeDecision.KEEP_ARMED;
    return ConsumeDecision.CONSUME_AND_START;
  }
}
