package com.deepseekharness.app.util;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

/**
 * LAN sharing on the fixed local port number. The current app serves its
 * usable addresses on the same numeric port as the loopback Web backend
 * ({@code 127.0.0.1:3080}), but on per-address sockets, never on the
 * conflicting wildcard: a {@code 0.0.0.0:3080} bind would steal or collide
 * with the backend listener. 3081 stays with the legacy installation and
 * 3082 stays reserved (historical, never reused for a new listener).
 *
 * <p>Only numeric literals are ever bound: a hostname would trigger a DNS
 * lookup and let a spoofed name redirect the listen, so it fails closed
 * before any socket is opened.
 */
public final class LanPortPolicy {
  public static final int LEGACY_PORT = 3081;
  public static final int CURRENT_PORT = 3080;
  public static final int SHARED_PORT = 3080;

  /** Historical LAN port (build196); reserved but no longer bound by anyone. */
  public static final int HISTORICAL_PORT = 3082;

  private LanPortPolicy() {}

  public static int preferred(String applicationId) {
    return "com.dsh.client".equals(applicationId) ? LEGACY_PORT : CURRENT_PORT;
  }

  /**
   * The shared fixed port 3080 is deliberately NOT reserved: it is the
   * loopback Web backend and, on per-address sockets, the LAN listener. Only
   * the legacy 3081 and the historical 3082 stay off-limits for new Web
   * listeners so old bookmarks never become a different service.
   */
  public static boolean reserved(int port) {
    return port == LEGACY_PORT || port == HISTORICAL_PORT;
  }

  /**
   * Bind one port on each given numeric address, keeping every success. A busy
   * address is skipped (its {@link BindException} is remembered); a hostname
   * fails closed immediately instead of triggering a DNS lookup; any other
   * failure aborts immediately. With no success the last busy cause — or an
   * unavailable marker when nothing was even attempted — is thrown visibly.
   * Never falls back to another port and never disturbs an occupying process.
   *
   * <p>127.0.0.1 is never passed in by callers: the loopback fixed port
   * belongs exclusively to the local dsh backend, even before it starts or
   * across its restarts. The proxy must not occupy loopback to satisfy a
   * test; fixtures resolve a real bound address through the service instead.
   */
  /**
   * Bind one port on each given numeric address, keeping every success. A busy
   * address is skipped (its {@link BindException} is remembered); a hostname
   * fails closed immediately instead of triggering a DNS lookup; any other
   * failure aborts immediately. With no success the last busy cause — or an
   * unavailable marker when nothing was even attempted — is thrown visibly.
   * Never falls back to another port and never disturbs an occupying process.
   *
   * <p>127.0.0.1 is never passed in by callers: the loopback fixed port
   * belongs exclusively to the local dsh backend, even before it starts or
   * across its restarts. The proxy must not occupy loopback to satisfy a
   * test; fixtures resolve a real bound address through the service instead.
   */
  public static java.util.List<ServerSocket> bindEach(int port, java.util.List<String> addresses)
      throws IOException {
    if (port < 1 || port > 65535) throw new IllegalArgumentException("LAN_PORT_RANGE");
    java.util.List<ServerSocket> bound = new java.util.ArrayList<>();
    BindException busy = null;
    if (addresses != null) {
      for (String ip : addresses) {
        if (!LanAddressPolicy.numericIpLiteral(ip)) throw new IOException("LAN_NON_LITERAL: " + ip);
        try {
          bound.add(bindOnce(ip, port));
        } catch (BindException occupied) {
          busy = occupied;
        }
      }
    }
    if (bound.isEmpty()) {
      if (busy != null) throw busy;
      throw new BindException("LAN_SHARED_PORT_UNAVAILABLE: " + port);
    }
    return bound;
  }

  private static ServerSocket bindOnce(String address, int port) throws IOException {
    ServerSocket socket = new ServerSocket();
    try {
      socket.setReuseAddress(true);
      socket.bind(new InetSocketAddress(address, port));
      return socket;
    } catch (IOException | RuntimeException error) {
      try {
        socket.close();
      } catch (IOException closing) {
        error.addSuppressed(closing);
      }
      throw error;
    }
  }
}
