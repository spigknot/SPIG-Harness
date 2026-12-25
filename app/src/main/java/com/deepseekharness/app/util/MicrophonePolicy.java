package com.deepseekharness.app.util;

import java.net.URI;
import java.util.Locale;

/** 麦克风只开放给本次已验证的网页来源，不把相同端口的不同主机名视为同源。 */
public final class MicrophonePolicy {
  private MicrophonePolicy() {}

  private static URI local(String value) {
    try {
      URI uri = new URI(value);
      if (!"http".equalsIgnoreCase(uri.getScheme())
          || uri.getRawUserInfo() != null
          || uri.getPort() < 1
          || uri.getPort() > 65535
          || uri.getHost() == null) return null;
      String host = uri.getHost();
      return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) ? uri : null;
    } catch (Exception invalid) {
      return null;
    }
  }

  private static URI remoteHttps(String value) {
    if (value == null) return null;
    try {
      URI uri = new URI(value.trim());
      if (!"https".equalsIgnoreCase(uri.getScheme())
          || uri.getRawUserInfo() != null
          || uri.getHost() == null
          || uri.getHost().isEmpty()) return null;
      int port = uri.getPort();
      if (port != -1 && (port < 1 || port > 65535)) return null;
      String host = uri.getHost().toLowerCase(Locale.ROOT);
      if ("localhost".equals(host) || "[::1]".equals(host) || host.startsWith("127.")) return null;
      return uri;
    } catch (Exception invalid) {
      return null;
    }
  }

  private static int httpsPort(URI uri) {
    return uri.getPort() > 0 ? uri.getPort() : 443;
  }

  public static boolean trustedOrigin(String requestingOrigin, String baseUrl) {
    URI source = local(requestingOrigin), base = local(baseUrl);
    return source != null
        && base != null
        && source.getPort() == base.getPort()
        && source.getHost().equalsIgnoreCase(base.getHost());
  }

  /** 远程标签只允许用户配置的 HTTPS 同源申请麦克风；回环地址、HTTP、userinfo 与跨源均拒绝。 */
  public static boolean trustedRemoteOrigin(String requestingOrigin, String tabUrl) {
    URI source = remoteHttps(requestingOrigin), base = remoteHttps(tabUrl);
    return source != null
        && base != null
        && httpsPort(source) == httpsPort(base)
        && source.getHost().equalsIgnoreCase(base.getHost());
  }

  public static boolean audioOnly(String[] resources) {
    return resources != null
        && resources.length == 1
        && "android.webkit.resource.AUDIO_CAPTURE".equals(resources[0]);
  }
}
