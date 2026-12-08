package com.deepseekharness.app.util;

/**
 * Workspace compartilhado do SIG: default na raiz compartilhada, guest correto e fail-closed.
 *
 * <p>Puro (zero import Android) para ter unit test obrigatório. Nunca cria, move ou apaga
 * arquivos; só classifica strings. Substituição silenciosa por workspace privado é proibida:
 * compartilhado sem permissão retorna {@code NEED_PERMISSION}, nunca um caminho privado.
 * Destinos compartilhados explícitos são sempre preservados (nunca colapsados para Projetos).
 */
public final class SigSharedWorkdir {
  private SigSharedWorkdir() {}

  /** Default canônico do SIG (host e guest): mesma string do SIG-Harness. */
  public static final String SHARED_CANONICAL = "/storage/emulated/0/Projetos";

  /** Alias que é a mesma escolha (mesmo bind), nunca um lugar novo. */
  public static final String SHARED_ALIAS_SD = "/sdcard/Projetos";

  /** Workspace privado legado: só para segredos (ex. `.env` do reset), nunca como fallback silencioso do Web. */
  public static final String LEGACY_PRIVATE = "/root/deepseek-harness";

  public enum Decision {
    USE_SHARED,
    KEEP_EXISTING,
    NEED_PERMISSION
  }

  public static final class Resolved {
    public final Decision decision;
    public final String workdir;

    Resolved(Decision decision, String workdir) {
      this.decision = decision;
      this.workdir = workdir;
    }
  }

  /**
   * Blank/null vira default canônico; {@code /sdcard/...} remapeia para
   * {@code /storage/emulated/0/...} preservando o sufixo; resto preservado (só tira `/` final).
   */
  public static String canonicalize(String value) {
    if (value == null || value.trim().isEmpty()) return SHARED_CANONICAL;
    String trimmed = value.trim();
    if (trimmed.equals("/sdcard")) return "/storage/emulated/0";
    if (trimmed.startsWith("/sdcard/"))
      trimmed = "/storage/emulated/0/" + trimmed.substring("/sdcard/".length());
    while (trimmed.endsWith("/") && trimmed.length() > 1)
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    return trimmed;
  }

  /** Compartilhado = canônico, alias ou qualquer coisa sob as raízes compartilhadas. */
  public static boolean isShared(String value) {
    if (value == null) return false;
    String trimmed = value.trim();
    if (trimmed.isEmpty()) return false;
    String canon = canonicalize(trimmed);
    return canon.equals(SHARED_CANONICAL)
        || canon.startsWith(SHARED_CANONICAL + "/")
        || canon.equals("/storage/emulated/0")
        || canon.startsWith("/storage/emulated/0/")
        || canon.equals("/sdcard")
        || canon.startsWith("/sdcard/");
  }

  /** Só compartilhado exige grant; privado/custom nunca. Puro: grant vem do chamador. */
  public static boolean needsPermission(String stored, boolean granted) {
    if (granted) return false;
    if (stored == null || stored.trim().isEmpty()) return true;
    return isShared(stored);
  }

  /**
   * Resolve sem fallback silencioso e sem colapsar destinos. Compartilhado sem permissão =
   * NEED_PERMISSION com o próprio caminho compartilhado preservado (para mediação explícita);
   * nunca retorna privado no lugar.
   */
  public static Resolved resolve(String stored, boolean granted) {
    if (stored == null || stored.trim().isEmpty()) {
      if (granted) return new Resolved(Decision.USE_SHARED, SHARED_CANONICAL);
      return new Resolved(Decision.NEED_PERMISSION, SHARED_CANONICAL);
    }
    String canon = canonicalize(stored);
    if (isShared(canon)) {
      if (granted) return new Resolved(Decision.USE_SHARED, canon);
      return new Resolved(Decision.NEED_PERMISSION, canon);
    }
    return new Resolved(Decision.KEEP_EXISTING, canon);
  }

  /**
   * Workspace para o `.env` do reset: segredos ficam no privado. Compartilhado mapeia para o
   * privado legado de forma explícita (o chamador deve declarar na mensagem); privado/custom
   * preservado.
   */
  public static String privateEnvWorkspace(String workdir) {
    if (workdir == null || workdir.trim().isEmpty()) return LEGACY_PRIVATE;
    if (isShared(workdir)) return LEGACY_PRIVATE;
    return canonicalize(workdir);
  }
}
