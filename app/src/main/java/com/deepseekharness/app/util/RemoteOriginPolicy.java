package com.deepseekharness.app.util;

import java.net.URI;
import java.util.Locale;

/** Remota sem DSH local: normalização de endereço e fronteira de origem. Puro, sem Android. */
public final class RemoteOriginPolicy {
  private RemoteOriginPolicy() {}

  /** Destino de uma navegação a partir da aba remota. */
  public enum Destination {
    INTERNAL,
    EXTERNAL,
    BLOCKED
  }

  /**
   * Normaliza o endereço digitado para a forma canônica {@code scheme://host:porta/}.
   * Exige porta explícita e recusa loopback (local tem fluxo próprio), userinfo e
   * esquemas fora de http/https. Retorna null quando inválido.
   */
  public static String normalizeAddress(String value) {
    if (value == null) return null;
    String address = value.trim();
    if (address.isEmpty()) return null;
    int schemeEnd = address.indexOf("://");
    if (schemeEnd < 0) address = "http://" + address;
    else
      address =
          address.substring(0, schemeEnd).toLowerCase(Locale.ROOT) + address.substring(schemeEnd);
    URI url;
    try {
      url = new URI(address);
    } catch (Exception invalid) {
      return null;
    }
    String scheme = url.getScheme();
    if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
    String host = url.getHost();
    if (host == null || host.isEmpty() || url.getRawUserInfo() != null) return null;
    int port = url.getPort();
    if (port < 1 || port > 65535) return null;
    String lower = host.toLowerCase(Locale.ROOT);
    // Faixa 127/8 + nomes que imitam loopback (127.0.0.1.evil): remota nunca é este aparelho.
    if (lower.equals("localhost") || lower.equals("[::1]") || lower.startsWith("127.")) return null;
    return scheme + "://" + lower + ":" + port + "/";
  }

  /** Mesma origem: esquema + host + porta efetiva iguais. */
  public static boolean sameOrigin(String tabUrl, String candidate) {
    URI tab = parseHttp(tabUrl);
    URI other = parseHttp(candidate);
    if (tab == null || other == null) return false;
    return tab.getScheme().equalsIgnoreCase(other.getScheme())
        && tab.getHost().equalsIgnoreCase(other.getHost())
        && effectivePort(tab) == effectivePort(other);
  }

  /** Para onde vai uma navegação da aba: dentro, navegador externo ou bloqueada. */
  public static Destination navigationAction(String tabUrl, String target) {
    if (target == null) return Destination.BLOCKED;
    String scheme = schemeOf(target);
    if (!"http".equals(scheme) && !"https".equals(scheme)) return Destination.BLOCKED;
    return sameOrigin(tabUrl, target) ? Destination.INTERNAL : Destination.EXTERNAL;
  }

  /**
   * Overload legado (String, sem gesto): nunca abre app externo; só a mesma origem
   * navega, todo o resto bloqueia dentro da aba.
   */
  public static boolean legacyNavigationBlocked(String tabUrl, String target) {
    return navigationAction(tabUrl, target) != Destination.INTERNAL;
  }

  /** Download direto só http(s) da mesma origem; blob:/data: exigem mesma-origem. */
  public static boolean downloadAllowed(String tabUrl, String url) {
    if (url == null) return false;
    String scheme = schemeOf(url);
    if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
    return sameOrigin(tabUrl, url);
  }

  /** Conteúdo que a página pode exibir/baixar no contexto da aba. */
  public static boolean pageDownload(String tabUrl, String url) {
    if (tabUrl == null || url == null) return false;
    if (downloadAllowed(tabUrl, url)) return true;
    if (url.startsWith("data:")) return true;
    if (url.startsWith("blob:")) return sameOrigin(tabUrl, url.substring(5));
    return false;
  }

  /**
   * Cookies nunca copiados entre hosts (a plataforma os escopa por host, não por porta);
   * só a mesma origem compartilha neste launcher.
   */
  public static boolean cookieTransferAllowed(String fromUrl, String toUrl) {
    if (fromUrl == null || toUrl == null) return false;
    return sameOrigin(fromUrl, toUrl);
  }

  /** Resolve o Location de um redirect contra a URL atual; null quando ausente/inválido. */
  public static String resolveRedirect(String currentUrl, String location) {
    if (currentUrl == null || location == null || location.trim().isEmpty()) return null;
    try {
      String resolved =
          new java.net.URL(new java.net.URL(currentUrl.trim()), location.trim()).toString();
      if (parseHttp(resolved) == null) return null;
      return resolved;
    } catch (Exception invalid) {
      return null;
    }
  }

  /**
   * URI do seletor que pode voltar à página remota: só content:// de outro provider.
   * URI do próprio provider do app, file:// ou autoridade vazia nunca entram.
   */
  public static String externalContentUri(String uri, String ownAuthority) {
    java.util.List<String> own =
        ownAuthority == null
            ? java.util.Collections.emptyList()
            : java.util.Collections.singletonList(ownAuthority);
    return externalContentUri(uri, own);
  }

  /**
   * Variante com todas as autoridades próprias (ex.: .updates, .documents, .shizuku,
   * com sufixo de flavor). Autoridade com userId@ é rejeitada sem interpretar.
   */
  public static String externalContentUri(String uri, java.util.Collection<String> ownAuthorities) {
    if (uri == null) return null;
    String value = uri.trim();
    if (!value.regionMatches(true, 0, "content://", 0, 10)) return null;
    String rest = value.substring(10);
    int end = rest.indexOf('/');
    String authority = (end < 0 ? rest : rest.substring(0, end)).trim();
    if (authority.isEmpty() || authority.indexOf('@') >= 0) return null;
    if (ownAuthorities != null) {
      for (String own : ownAuthorities) {
        if (own != null && authority.equalsIgnoreCase(own.trim())) return null;
      }
    }
    return value;
  }

  /** Escopo da manutenção de auth local: só o serviço de loopback. */
  public static boolean isLoopbackService(String url) {
    URI parsed = parseHttp(url);
    if (parsed == null) return false;
    String host = parsed.getHost();
    return "http".equalsIgnoreCase(parsed.getScheme())
        && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host));
  }

  private static URI parseHttp(String value) {
    if (value == null) return null;
    try {
      URI url = new URI(value.trim());
      String scheme = url.getScheme();
      if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
          || url.getHost() == null) return null;
      return url;
    } catch (Exception invalid) {
      return null;
    }
  }

  private static String schemeOf(String value) {
    try {
      String scheme = new URI(value.trim()).getScheme();
      return scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
    } catch (Exception invalid) {
      return "";
    }
  }

  private static int effectivePort(URI url) {
    int port = url.getPort();
    if (port > 0) return port;
    return "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
  }
}
