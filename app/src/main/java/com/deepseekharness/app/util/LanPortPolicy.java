package com.deepseekharness.app.util;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

/**
 * LAN sharing on the fixed local port number. The current app serves its LAN
 * addresses on the same numeric port as the loopback Web backend
 * ({@code 127.0.0.1:3080}), but on per-address sockets, never on the
 * conflicting wildcard: a {@code 0.0.0.0:3080} bind would steal or collide
 * with the backend listener. 3081 stays with the legacy installation and
 * 3082 stays reserved (historical, never reused for a new listener).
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

  /** The loopback candidate is bound too when free (host fixtures, auto-mode user address). */
  public static final String LOOPBACK_ADDRESS = "127.0.0.1";

  /**
   * Keep only numeric LAN-bindable IPv4 candidates (RFC 1918 plus CGNAT
   * 100.64/10 for Tailscale), preserving order and dropping duplicates,
   * loopback literals, public addresses, IPv6 and blanks. Never a hostname:
   * binding must not trigger a DNS lookup or serve a spoofed name.
   */
  public static java.util.List<String> lanBindAddresses(
      java.util.Collection<String> candidates) {
    java.util.List<String> addresses = new java.util.ArrayList<>();
    if (candidates == null) return addresses;
    for (String candidate : candidates) {
      if (candidate == null) continue;
      String ip = candidate.trim();
      if (ip.isEmpty()
          || !LanAddressPolicy.privateIpv4(ip)
          || addresses.contains(ip)) continue;
      addresses.add(ip);
    }
    return addresses;
  }

  /**
   * Every address the proxy accepts connections on: the loopback user address
   * first (skipped automatically when the fixed backend owns it), then each
   * LAN-bindable address (Wi-Fi and Tailscale simultaneously). Hostnames never
   * enter this list, so no DNS resolution can redirect the bind.
   */
  public static java.util.List<String> allBindAddresses(
      java.util.Collection<String> discoveryAddresses) {
    java.util.List<String> addresses = new java.util.ArrayList<>();
    addresses.add(LOOPBACK_ADDRESS);
    for (String ip : lanBindAddresses(discoveryAddresses))
      if (!addresses.contains(ip)) addresses.add(ip);
    return addresses;
  }

  /**
   * Bind the shared numeric port on one specific address at a time and keep
   * the first success. A busy address is tried next; when every candidate is
   * busy the last {@link BindException} is rethrown visibly. Never falls back
   * to another port and never disturbs the occupying process.
   */
  public static ServerSocket bindOnAddresses(int port, java.util.List<String> addresses)
      throws IOException {
    if (port < 1 || port > 65535) throw new IllegalArgumentException("LAN_PORT_RANGE");
    if (addresses == null || addresses.isEmpty())
      throw new BindException("LAN_SHARED_PORT_UNAVAILABLE: " + port);
    BindException busy = null;
    for (String ip : addresses) {
      try {
        return bindOnce(ip, port);
      } catch (BindException occupied) {
        busy = occupied;
      }
    }
    if (busy != null) throw busy;
    throw new BindException("LAN_SHARED_PORT_UNAVAILABLE: " + port);
  }

  /**
   * Bind the shared port on every intended address and keep all successes:
   * Wi-Fi and Tailscale listeners share the numeric port simultaneously, and
   * accepting connections is never limited to the first address. A busy
   * address is skipped visibly (logged by the caller); only when no address
   * can be held does the last {@link BindException} surface. Never falls back
   * to another port and never disturbs an occupying process.
   */
  public static java.util.List<ServerSocket> bindAll(int preferred) throws IOException {
    if (preferred < 1 || preferred > 65535) throw new IllegalArgumentException("LAN_PORT_RANGE");
    if (preferred != SHARED_PORT) return java.util.List.of(bind(preferred));
    return bindEach(
        SHARED_PORT, allBindAddresses(LanAddressPolicy.currentDiscovery().addresses()));
  }

  /**
   * Bind one port on each given numeric address, keeping every success. A busy
   * address is skipped (its {@link BindException} is remembered); any other
   * failure aborts immediately. With no success the last busy cause — or an
   * unavailable marker when nothing was even attempted — is thrown visibly.
   */
  static java.util.List<ServerSocket> bindEach(int port, java.util.List<String> addresses)
      throws IOException {
    if (port < 1 || port > 65535) throw new IllegalArgumentException("LAN_PORT_RANGE");
    java.util.List<ServerSocket> bound = new java.util.ArrayList<>();
    BindException busy = null;
    if (addresses != null) {
      for (String ip : addresses) {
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

  /** Return the held listener itself, never a port discovered by opening and closing a probe. */
  public static ServerSocket bind(int preferred) throws IOException {
    if (preferred < 1 || preferred > 65535) throw new IllegalArgumentException("LAN_PORT_RANGE");
    if (preferred == SHARED_PORT) {
      return bindOnAddresses(
          SHARED_PORT,
          lanBindAddresses(LanAddressPolicy.currentDiscovery().addresses()));
    }
    try {
      return bindOnce(preferred);
    } catch (BindException busy) {
      if (!BridgePortPolicy.addressInUse(busy)) throw busy;
      return bindOnce(0);
    }
  }

  private static ServerSocket bindOnce(int port) throws IOException {
    return bindOnce("0.0.0.0", port);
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
