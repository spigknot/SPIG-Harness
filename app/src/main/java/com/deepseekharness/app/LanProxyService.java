package com.deepseekharness.app;

import android.content.Context;
import android.util.Log;

import com.deepseekharness.app.util.Constants;
import com.deepseekharness.app.util.SensitiveData;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import com.deepseekharness.app.util.HttpProtocol;
import com.deepseekharness.app.util.SocketDispatch;
import com.deepseekharness.app.util.LanNetworkState;

/**
 * Optional LAN bridge for the dsh Web UI.
 *
 * <p>dsh itself is always loopback-only. This service is the only component
 * that binds the LAN address and it never forwards the dsh launch token or a
 * backend Set-Cookie header to a LAN client. The dsh BrowserAuth cookie is
 * captured after an internal loopback exchange and retained only in memory.</p>
 */
public final class LanProxyService {

  private static final String TAG = "DSHA-LanProxy";
  private static final String PREF_LAN_TOKEN = Constants.KEY_LAN_TOKEN_V2;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Historical preference only; published links must use port(generation). */
  public static final int LAN_PORT = com.deepseekharness.app.util.LanPortPolicy.LEGACY_PORT;

  public static final int DEFAULT_BACKEND_PORT = 3080;

  private static final com.deepseekharness.app.util.LanTokenState LAN_TOKEN =
      new com.deepseekharness.app.util.LanTokenState();

  /**
   * BrowserAuth state is published as one immutable reference.  Keeping the
   * generation and cookie in separate volatile fields would allow a request
   * to observe a generation from one dsh run and a cookie from another.
   */
  private static final class AuthState {
    final String cookie;
    final long generation;

    AuthState(String cookie, long generation) {
      this.cookie = cookie;
      this.generation = generation;
    }
  }

  private static final AuthState NO_DSH_AUTH = new AuthState("", 0);
  private static volatile AuthState dshAuth = NO_DSH_AUTH;

  /**
   * Opaque, immutable request credential lease.  It is deliberately not
   * serializable and exposes no cookie accessor; it only lets a handler
   * prove its prior snapshot still belongs to the live dsh generation.
   */
  static final class AuthSnapshot {
    private final AuthState state;

    private AuthSnapshot(AuthState state) {
      this.state = state;
    }
  }

  /** One bind/listener lifetime.  An old accept loop must never tear down a new one. */
  private static final class ProxyRun {
    final long epoch;
    final long generation;
    final int backendPort;
    final String passwordVerifier;
    final boolean rememberDevices;
    final Context appContext;
    /** Remembered-device snapshot (hashes only); replaced atomically on pairing. */
    volatile java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> pairings;
    /**
     * Effective serving policy per bound local address, replaced atomically
     * on bind/rebind. A request is authorized by the mode of the socket that
     * accepted it — never by a client-declared Host or Origin.
     */
    volatile java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding>
        bindings = java.util.Collections.emptyMap();
    /** Serving policy snapshot used for rebinds; settings changes restart the run. */
    volatile LanPolicy policy;
    /**
     * Operator-allowlisted hostnames per bound local address, replaced atomically
     * with bindings. Empty means numeric-IP-only checking (the default).
     */
    volatile java.util.Map<String, java.util.List<String>> hostnames =
        java.util.Collections.emptyMap();
    /**
     * Automatically confirmed Tailscale self-names per bound local address,
     * rebuilt by the background refresh and never persisted. Manual rules win:
     * the effective allowlist is the union with {@link #hostnames}.
     */
    volatile java.util.Map<String, java.util.List<String>> autoHostnames =
        java.util.Collections.emptyMap();
    final SocketDispatch dispatch = new SocketDispatch("dsha-lan", 32, 8, 16, 8);
    final LanNetworkState network = new LanNetworkState();
    final LanLoginThrottle loginThrottle = new LanLoginThrottle();
    volatile boolean active = true;

    /** Set only after at least one ServerSocket bind has completed successfully. */
    volatile boolean bound;

    /** Every held listener: each LAN address on the shared port. Never loopback. */
    final java.util.List<ServerSocket> servers = new java.util.ArrayList<>();
    final java.util.List<Thread> workers = new java.util.ArrayList<>();
    volatile Thread acceptThread;

    ProxyRun(
        long epoch,
        long generation,
        int backendPort,
        String passwordVerifier,
        boolean rememberDevices,
        java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> pairings,
        Context appContext) {
      this.epoch = epoch;
      this.generation = generation;
      this.backendPort = backendPort;
      this.passwordVerifier = passwordVerifier;
      this.rememberDevices = rememberDevices;
      this.pairings = pairings;
      this.appContext = appContext;
    }
  }

  private static volatile ProxyRun activeRun;
  private static long nextRunEpoch;
  /**
   * Single background thread for Tailscale self-name confirmation. Never on
   * the request path and never blocking bind/start: lookups carry their own
   * timeouts and any outcome (including failure) leaves serving unchanged.
   */
  private static final java.util.concurrent.ExecutorService autoNames =
      java.util.concurrent.Executors.newSingleThreadExecutor(
          r -> {
            Thread thread = new Thread(r, "dsha-lan-autonames");
            thread.setDaemon(true);
            return thread;
          });
  /* Retained for the package-private rewriteResponse(String) test helper. */
  private static volatile int backendPort = DEFAULT_BACKEND_PORT;
  private static volatile String logPath = "";
  private static final Object LOG_LOCK = new Object();
  private static final java.util.Map<String, Long> lastConnLog =
      new java.util.concurrent.ConcurrentHashMap<>();

  private LanProxyService() {}

  /** Serving policy snapshot: global, exceptions and hostname allowlist. */
  private static final class LanPolicy {
    final com.deepseekharness.app.util.LanMode global;
    final java.util.Map<String, com.deepseekharness.app.util.LanMode> exceptions;
    final java.util.Map<String, java.util.List<String>> hostnames;

    LanPolicy(
        com.deepseekharness.app.util.LanMode global,
        java.util.Map<String, com.deepseekharness.app.util.LanMode> exceptions,
        java.util.Map<String, java.util.List<String>> hostnames) {
      this.global = global;
      this.exceptions = exceptions;
      this.hostnames = hostnames;
    }
  }

  /** Read the serving policy; any failure falls back to deny (fail closed). */
  private static LanPolicy readPolicy(Context ctx) {
    com.deepseekharness.app.util.LanMode global =
        com.deepseekharness.app.util.LanMode.PASSWORD;
    java.util.Map<String, com.deepseekharness.app.util.LanMode> exceptions =
        new java.util.LinkedHashMap<>();
    java.util.Map<String, java.util.List<String>> hostnames = new java.util.LinkedHashMap<>();
    try {
      android.content.SharedPreferences prefs =
          ctx.getApplicationContext()
              .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
      global =
          com.deepseekharness.app.util.LanMode.parseGlobal(
              prefs.getString(
                  com.deepseekharness.app.util.Constants.KEY_LAN_POLICY, "password"));
      exceptions =
          com.deepseekharness.app.util.LanInterfacePolicy.parseExceptions(
              prefs.getString(
                  com.deepseekharness.app.util.Constants.KEY_LAN_IFACE_MODES, ""));
      hostnames =
          com.deepseekharness.app.util.LanInterfacePolicy.parseHostnames(
              prefs.getString(
                  com.deepseekharness.app.util.Constants.KEY_LAN_HOSTNAMES, ""));
    } catch (Throwable ignored) {
      global = com.deepseekharness.app.util.LanMode.PASSWORD;
      exceptions = new java.util.LinkedHashMap<>();
      hostnames = new java.util.LinkedHashMap<>();
    }
    return new LanPolicy(global, exceptions, hostnames);
  }

  /** Allowlisted hostnames for one bound address (empty = numeric-only). */
  private static java.util.List<String> hostnamesFor(
      LanPolicy policy, com.deepseekharness.app.util.LanInterfacePolicy.Binding binding) {
    if (policy == null || binding == null || binding.ifName() == null) {
      return java.util.Collections.emptyList();
    }
    java.util.List<String> names = policy.hostnames.get(binding.ifName());
    return names == null ? java.util.Collections.emptyList() : names;
  }

  /** Fire-and-forget self-name refresh; never blocks bind, start or serving. */
  static void refreshAutoHostnames(ProxyRun run) {
    if (run == null) return;
    autoNames.execute(
        () -> {
          try {
            refreshAutoHostnamesOnce(run);
          } catch (RuntimeException dropped) {
            // A failed confirmation changes nothing: IP and manual names keep serving.
          }
        });
  }

  private static void refreshAutoHostnamesOnce(ProxyRun run) {
    if (run == null || run.appContext == null || !isActiveRun(run)) return;
    LanVpnNetworks.VpnInfo vpn = LanVpnNetworks.current(run.appContext);
    java.util.Map<String, java.util.List<String>> fresh =
        new java.util.LinkedHashMap<>();
    if (vpn != null && vpn.ifName != null && !vpn.dnsServers.isEmpty()) {
      java.util.List<String> ips =
          new java.util.ArrayList<>(
              com.deepseekharness.app.util.LanTailscaleNames.candidates(
                  com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().entries(),
                  vpn.ifName));
      if (run.bindings != null) ips.retainAll(run.bindings.keySet());
      if (!ips.isEmpty()) {
        java.util.Map<String, java.util.List<String>> resolved =
            com.deepseekharness.app.util.LanDns.resolveAll(
                ips, vpn.dnsServers, vpn.domains, 2000);
        for (java.util.Map.Entry<String, java.util.List<String>> entry :
            resolved.entrySet()) {
          if (entry.getKey() != null
              && entry.getValue() != null
              && !entry.getValue().isEmpty()) fresh.put(entry.getKey(), entry.getValue());
        }
      }
    }
    synchronized (LanProxyService.class) {
      if (!isActiveRunLocked(run)) return;
      run.autoHostnames = java.util.Collections.unmodifiableMap(fresh);
    }
    if (!fresh.isEmpty()) {
      java.util.Set<String> ifaces = new java.util.TreeSet<>();
      if (run.bindings != null) {
        for (String ip : fresh.keySet()) {
          com.deepseekharness.app.util.LanInterfacePolicy.Binding binding =
              run.bindings.get(ip);
          if (binding != null && binding.ifName() != null) ifaces.add(binding.ifName());
        }
      }
      if (com.deepseekharness.app.util.LanLogDedupe.shouldLog(
          "autohost-" + run.epoch + "-" + String.join(",", ifaces),
          System.currentTimeMillis(),
          300_000L))
        log(
            com.deepseekharness.app.util.UiText.format(
                "LAN 自动主机名：%s 共 %s 个（手动规则不变）",
                String.join(", ", ifaces), fresh.size()));
    }
  }

  /** Automatically confirmed self-names grouped by interface; read-only, no credentials. */
  public static synchronized java.util.Map<String, java.util.List<String>> autoHostnamesByInterface() {
    java.util.Map<String, java.util.List<String>> out = new java.util.LinkedHashMap<>();
    ProxyRun run = activeRun;
    if (run == null || !run.active || run.bindings == null) return out;
    java.util.Map<String, java.util.List<String>> auto = run.autoHostnames;
    if (auto == null) return out;
    for (java.util.Map.Entry<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> entry :
        run.bindings.entrySet()) {
      java.util.List<String> names = auto.get(entry.getKey());
      if (entry.getValue() != null
          && entry.getValue().ifName() != null
          && names != null
          && !names.isEmpty())
        out.put(
            entry.getValue().ifName(), java.util.Collections.unmodifiableList(names));
    }
    return out;
  }

  /**
   * Return this process's 256-bit LAN credential; revoked stored values are never reused.
   * While a listener is bound, the held generation's credential is returned so
   * fixtures and audits exercise the exact value the sockets enforce.
   */
  public static synchronized String getLanToken(Context ctx) {
    ProxyRun run = activeRun;
    if (run != null && !run.servers.isEmpty() && isValidLanToken(LAN_TOKEN.current()))
      return LAN_TOKEN.current();
    String generated =
        LAN_TOKEN.ensure(
            () -> {
              byte[] bytes = new byte[32];
              RANDOM.nextBytes(bytes);
              return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            });
    try {
      if (ctx != null) {
        ctx.getApplicationContext()
            .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_LAN_TOKEN, generated)
            .apply();
      }
    } catch (Throwable ignored) {
    }
    return generated;
  }

  private static boolean isValidLanToken(String value) {
    return com.deepseekharness.app.util.LanTokenState.valid(value);
  }

  /** Load and prune the remembered-device store (hashes only, never secrets). */
  private static java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device>
      loadPairings(Context ctx) {
    try {
      String raw =
          ctx.getApplicationContext()
              .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
              .getString(com.deepseekharness.app.util.Constants.KEY_LAN_PAIRINGS, "");
      return com.deepseekharness.app.util.LanDevicePairing.prune(
          com.deepseekharness.app.util.LanDevicePairing.parse(raw), System.currentTimeMillis());
    } catch (Throwable ignored) {
      return new java.util.LinkedHashMap<>();
    }
  }

  private static void savePairings(
      Context ctx,
      java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> store) {
    try {
      ctx.getApplicationContext()
          .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
          .edit()
          .putString(
              com.deepseekharness.app.util.Constants.KEY_LAN_PAIRINGS,
              com.deepseekharness.app.util.LanDevicePairing.serialize(store))
          .apply();
    } catch (Throwable ignored) {
      // A persistence failure only loses the pairing, never the session login.
    }
  }

  /**
   * Publish one BrowserAuth cookie for the current dsh generation. The
   * caller must have obtained it from a loopback 303 exchange.
   */
  public static synchronized boolean setDshAuthCookie(String cookie, long generation) {
    if (!isValidDshCookie(cookie) || generation <= 0) return false;
    String normalized = cookie.trim();
    ProxyRun run = activeRun;
    // A different dsh generation must never reuse the old listener. A
    // same-generation cookie refresh is safe: existing workers retain an
    // old AuthState snapshot and fail the identity check below, while new
    // requests receive only the replacement cookie.
    if (run != null && run.generation != generation) {
      deactivateRunLocked(run);
      closeRunSockets(run);
    }
    dshAuth = new AuthState(normalized, generation);
    return true;
  }

  /** Clear the in-memory backend credential when dsh stops or restarts. */
  public static synchronized void clearDshAuth(long generation) {
    AuthState current = dshAuth;
    if (generation == 0 || current.generation == generation) {
      LAN_TOKEN.revoke();
      dshAuth = NO_DSH_AUTH;
      ProxyRun run = activeRun;
      if (run != null && (generation == 0 || run.generation == generation)) {
        deactivateRunLocked(run);
        closeRunSockets(run);
      }
    }
  }

  public static boolean hasDshAuth(long generation) {
    return hasDshAuth(dshAuth, generation);
  }

  private static boolean hasDshAuth(AuthState state, long generation) {
    return state != null
        && generation > 0
        && generation == state.generation
        && isValidDshCookie(state.cookie);
  }

  /** Return an opaque coherent credential snapshot for the requested generation. */
  static synchronized AuthSnapshot snapshotDshAuth(long generation) {
    AuthState current = dshAuth;
    return hasDshAuth(current, generation) ? new AuthSnapshot(current) : null;
  }

  /** True only while a previously acquired credential snapshot is still current. */
  static synchronized boolean isCurrentDshAuth(AuthSnapshot snapshot) {
    return snapshot != null
        && dshAuth == snapshot.state
        && hasDshAuth(snapshot.state, snapshot.state.generation);
  }

  private static synchronized AuthSnapshot snapshotDshAuth(ProxyRun run) {
    if (!isActiveRunLocked(run)) return null;
    AuthState current = dshAuth;
    return hasDshAuth(current, run.generation) ? new AuthSnapshot(current) : null;
  }

  private static synchronized boolean isCurrentDshAuth(ProxyRun run, AuthSnapshot snapshot) {
    return snapshot != null
        && isActiveRunLocked(run)
        && dshAuth == snapshot.state
        && hasDshAuth(snapshot.state, run.generation);
  }

  private static boolean isValidDshCookie(String cookie) {
    if (cookie == null) return false;
    int semi = cookie.indexOf(';');
    if (semi >= 0) cookie = cookie.substring(0, semi);
    int eq = cookie.indexOf('=');
    if (eq <= 0 || eq != cookie.lastIndexOf('=')) return false;
    String name = cookie.substring(0, eq);
    String value = cookie.substring(eq + 1);
    return name.startsWith("dsh-auth-")
        && name.length() > "dsh-auth-".length()
        && name.matches("dsh-auth-[A-Za-z0-9_-]+")
        && value.matches("[A-Za-z0-9_.-]+")
        && value.length() <= 4096;
  }

  /**
   * Select the BrowserAuth cookie from an HTTP response without assuming it
   * is the first {@code Set-Cookie} field. Android URLConnection variants
   * differ in whether repeated headers are returned as a list or one comma
   * separated value, so inspect both shapes and accept only dsh-auth pairs.
   */
  static String extractDshAuthCookie(
      java.util.Map<String, ? extends java.util.List<String>> headers) {
    if (headers == null || headers.isEmpty()) return null;
    for (java.util.Map.Entry<String, ? extends java.util.List<String>> entry : headers.entrySet()) {
      if (entry.getKey() == null || !entry.getKey().equalsIgnoreCase("Set-Cookie")) {
        continue;
      }
      java.util.List<String> values = entry.getValue();
      if (values == null) continue;
      for (String value : values) {
        if (value == null || value.isEmpty()) continue;
        for (String segment : value.split(",")) {
          int semi = segment.indexOf(';');
          String pair = (semi >= 0 ? segment.substring(0, semi) : segment).trim();
          if (isValidDshCookie(pair)) return pair;
        }
      }
    }
    return null;
  }

  /** Compatibility overload: without an exchanged BrowserAuth cookie it does nothing. */
  public static synchronized void start(String rootfsDir, Context ctx) {
    start(rootfsDir, ctx, DEFAULT_BACKEND_PORT, dshAuth.generation);
  }

  /** Compatibility overload retained for service callers. */
  public static synchronized void start(String rootfsDir, Context ctx, int backend) {
    start(rootfsDir, ctx, backend, dshAuth.generation);
  }

  /** Start the LAN bridge only after a current BrowserAuth cookie is available. */
  public static synchronized void start(
      String rootfsDir, Context ctx, int backend, long generation) {
    if (!com.deepseekharness.app.bridge.LocalNetworkAccess.granted(ctx)) {
      stopLanListener();
      return;
    }
    if (ctx == null) return;
    // The explicit overload receives the authenticated actual port. An unknown
    // value cannot authorize forwarding to an unrelated service on port 3080.
    if (backend <= 0
        || backend > 65535
        || com.deepseekharness.app.util.WebPortPolicy.reserved(backend)) return;
    // Open-only serving needs no configured password (generation 0 pre-auth
    // boot binds fall in here). Anything password-gated without a verifier
    // can never authorize, so refuse exactly like before.
    LanPolicy servingPolicy = readPolicy(ctx);
    String passwordVerifier =
        ctx.getApplicationContext()
            .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
            .getString(com.deepseekharness.app.util.LanPassword.PREF_KEY, "");
    if (com.deepseekharness.app.util.LanInterfacePolicy.requiresPassword(
            servingPolicy.global, servingPolicy.exceptions)
        && (passwordVerifier == null || passwordVerifier.isEmpty())) return;
    // Generation 0 means pre-auth boot listening (serves 503 until the backend
    // authenticates); real generations still require current dsh auth.
    if (generation > 0 && !hasDshAuth(generation)) return;
    int resolvedBackend = backend;
    ProxyRun previous = activeRun;
    if (isActiveRunLocked(previous)) {
      if (previous.generation == generation && previous.backendPort == resolvedBackend) return;
      deactivateRunLocked(previous);
      closeRunSockets(previous);
    }
    getLanToken(ctx);
    if (!isValidLanToken(LAN_TOKEN.current())) return;
    boolean rememberDevices =
        ctx.getApplicationContext()
            .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
            .getBoolean(com.deepseekharness.app.util.Constants.KEY_LAN_REMEMBER, false);
    java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> pairings =
        loadPairings(ctx);
    logPath = rootfsDir == null ? "" : rootfsDir + "/root/dsh-lan.log";
    ProxyRun run =
        new ProxyRun(
            ++nextRunEpoch,
            generation,
            resolvedBackend,
            passwordVerifier,
            rememberDevices,
            pairings,
            ctx.getApplicationContext());
    // Keep the old compatibility field for rewriteResponse(String), but request
    // handling always uses the immutable port captured by ProxyRun.
    backendPort = resolvedBackend;
    activeRun = run;
    Thread accept = new Thread(() -> acceptLoop(run), "dsha-lan-accept-" + run.epoch);
    accept.setDaemon(true);
    run.acceptThread = accept;
    accept.start();
  }

  private static void acceptLoop(ProxyRun run) {
    java.util.List<ServerSocket> bound = new java.util.ArrayList<>();
    try {
      synchronized (LanProxyService.class) {
        if (!isActiveRunLocked(run)) return;
        // A retired, not-yet-bound accept thread cannot race a replacement
        // listener for the same port after start/stop changed the active run.
        // The fixed port is held on every intended address at once (Wi-Fi,
        // VPN mesh, Ethernet, cellular and hotspot together), never on the
        // conflicting wildcard, and never on loopback: 127.0.0.1:3080 belongs
        // exclusively to the local backend, before it starts and across its
        // restarts.
        bound = bindRunAddresses(run);
        for (ServerSocket ss : bound) ss.setSoTimeout(1000);
        run.servers.addAll(bound);
        run.bound = true;
      }
      for (ServerSocket ss : bound) {
        logBoundSocket(run, ss);
      }
      // Self-name confirmation runs in the background and never delays serving.
      refreshAutoHostnames(run);
      run.network.poll();
      for (int i = 0; i < bound.size(); i++) {
        final ServerSocket ss = bound.get(i);
        Thread worker =
            new Thread(() -> acceptOn(run, ss), "dsha-lan-accept-" + run.epoch + "-" + i);
        worker.setDaemon(true);
        synchronized (LanProxyService.class) {
          // A stop racing the bind cannot leak an untracked worker.
          if (!isActiveRunLocked(run)) return;
          run.workers.add(worker);
        }
        worker.start();
      }
      // Supervise: network changes rebind just the difference (new interfaces
      // inherit the serving policy); a failed observation retires the run
      // instead of serving blind. Interruption means a stop won the race.
      while (isActiveRun(run)) {
        try {
          Thread.sleep(1000);
        } catch (InterruptedException stopping) {
          Thread.currentThread().interrupt();
          break;
        }
        try {
          if (run.network.poll()) {
            run.dispatch.closeConnections();
            rebindChangedAddresses(run);
          }
        } catch (RuntimeException failed) {
          log("LAN 网络观察失败：" + failed.getClass().getSimpleName());
          synchronized (LanProxyService.class) {
            if (isActiveRunLocked(run)) deactivateRunLocked(run);
          }
          break;
        }
      }
      for (Thread worker : new java.util.ArrayList<>(run.workers)) {
        try {
          worker.join();
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          break;
        }
      }
    } catch (IOException e) {
      if (isActiveRun(run))
        log(
            com.deepseekharness.app.util.UiText.format(
                "LAN 代理绑定失败：%s", e.getClass().getSimpleName()));
    } catch (RuntimeException e) {
      // A denied bind or an OEM networking failure must retire this run instead
      // of escaping the accept thread and terminating the application process.
      // Report only the exception type; network exceptions can contain addresses.
      if (isActiveRun(run)) log("LAN 代理运行失败：" + e.getClass().getSimpleName());
    } finally {
      synchronized (LanProxyService.class) {
        for (ServerSocket ss : bound) {
          closeQuietly(ss);
          run.servers.remove(ss);
        }
        if (run.servers.isEmpty()) run.bound = false;
        if (activeRun == run) {
          run.active = false;
          activeRun = null;
        }
      }
      closeRunSockets(run);
      run.dispatch.close();
    }
  }

  /** Log one bound listener without credentials; interface and mode stay visible. */
  private static void logBoundSocket(ProxyRun run, ServerSocket ss) {
    String boundAddress =
        ss.getInetAddress() == null ? "" : ss.getInetAddress().getHostAddress();
    com.deepseekharness.app.util.LanInterfacePolicy.Binding binding =
        run.bindings == null ? null : run.bindings.get(boundAddress);
    String detail =
        binding == null
            ? boundAddress
            : boundAddress + " [" + binding.ifName() + "/" + binding.mode().name() + "]";
    log(
        com.deepseekharness.app.util.UiText.format(
            "LAN 代理已启动：%s:%s -> 127.0.0.1:%s", detail, ss.getLocalPort(), run.backendPort));
  }

  /**
   * Bind every serving address for this run and record its effective mode.
   * OFF interfaces are skipped visibly (logged by count, never bound).
   */
  private static java.util.List<ServerSocket> bindRunAddresses(ProxyRun run) throws IOException {
    com.deepseekharness.app.util.LanAddressPolicy.Discovery discovery =
        com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery();
    LanPolicy policy = readPolicy(run.appContext);
    java.util.List<com.deepseekharness.app.util.LanInterfacePolicy.Binding> wanted =
        com.deepseekharness.app.util.LanInterfacePolicy.resolve(
            discovery.entries(), policy.global, policy.exceptions);
    java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> bindings =
        new java.util.LinkedHashMap<>();
    java.util.List<String> ips = new java.util.ArrayList<>();
    int skipped = 0;
    for (com.deepseekharness.app.util.LanInterfacePolicy.Binding binding : wanted) {
      if (binding.mode() == com.deepseekharness.app.util.LanMode.OFF) {
        skipped++;
        continue;
      }
      ips.add(binding.ip());
      bindings.put(binding.ip(), binding);
    }
    if (skipped > 0)
      log(
          com.deepseekharness.app.util.UiText.format(
              "LAN 跳过 %s 个已关闭接口的地址", skipped));
    int preferred =
        com.deepseekharness.app.util.LanPortPolicy.preferred(
            com.deepseekharness.app.util.AppIdentity.applicationId());
    if (ips.isEmpty()) throw new java.net.BindException("LAN_SHARED_PORT_UNAVAILABLE: " + preferred);
    java.util.List<ServerSocket> bound =
        com.deepseekharness.app.util.LanPortPolicy.bindEach(preferred, ips);
    // Only actually held addresses become servable, so a busy address that
    // fell out of the bind can never authorize a request.
    java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> held =
        new java.util.LinkedHashMap<>();
    java.util.Map<String, java.util.List<String>> names = new java.util.LinkedHashMap<>();
    for (ServerSocket ss : bound) {
      String ip = ss.getInetAddress() == null ? "" : ss.getInetAddress().getHostAddress();
      if (!bindings.containsKey(ip)) continue;
      com.deepseekharness.app.util.LanInterfacePolicy.Binding binding = bindings.get(ip);
      held.put(ip, binding);
      java.util.List<String> allowed = policy.hostnames.get(binding.ifName());
      names.put(
          ip,
          allowed == null
              ? java.util.Collections.emptyList()
              : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(allowed)));
    }
    run.bindings = java.util.Collections.unmodifiableMap(held);
    run.hostnames = java.util.Collections.unmodifiableMap(names);
    run.policy = policy;
    logBindDiagnosis(run, discovery, ips, bindings, held);
    return bound;
  }

  /**
   * Read-only bind diagnosis: what enumeration saw vs what is actually held.
   * Counts and interface names only — never addresses, tokens or reasons
   * beyond busy/refused — and deduplicated so rebind flaps do not spam.
   */
  private static void logBindDiagnosis(
      ProxyRun run,
      com.deepseekharness.app.util.LanAddressPolicy.Discovery discovery,
      java.util.List<String> wanted,
      java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> bindings,
      java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> held) {
    java.util.Set<String> seenNames = new java.util.TreeSet<>();
    int entries = 0;
    if (discovery != null && discovery.entries() != null) {
      entries = discovery.entries().size();
      for (com.deepseekharness.app.util.LanAddressPolicy.Candidate candidate :
          discovery.entries()) {
        if (candidate != null && candidate.interfaceName() != null)
          seenNames.add(candidate.interfaceName());
      }
    }
    String summaryKey =
        "bind-" + run.epoch + "-" + entries + "-" + seenNames.size() + "-" + held.size();
    if (com.deepseekharness.app.util.LanLogDedupe.shouldLog(
        summaryKey, System.currentTimeMillis(), 60_000L))
      log(
          com.deepseekharness.app.util.UiText.format(
              "LAN 诊断：发现 %s 个可用地址（%s 个接口），已绑定 %s 个",
              entries, seenNames.size(), held.size()));
    java.util.List<String> missingNames = new java.util.ArrayList<>();
    if (wanted != null) {
      for (String ip : wanted) {
        if (held.containsKey(ip)) continue;
        com.deepseekharness.app.util.LanInterfacePolicy.Binding binding =
            bindings == null ? null : bindings.get(ip);
        String name =
            binding == null || binding.ifName() == null || binding.ifName().isEmpty()
                ? "?"
                : binding.ifName();
        if (!missingNames.contains(name)) missingNames.add(name);
      }
    }
    if (!missingNames.isEmpty()
        && com.deepseekharness.app.util.LanLogDedupe.shouldLog(
            "bind-missing-" + run.epoch + "-" + String.join(",", missingNames),
            System.currentTimeMillis(),
            60_000L))
      log(
          com.deepseekharness.app.util.UiText.format(
              "LAN 诊断：%s 个地址未能绑定，接口：%s（可能被占用或拒绝）",
              missingNames.size(), String.join(", ", missingNames)));
  }

  /**
   * Rebind just the difference after an interface/address change: close and
   * drop vanished addresses, bind and serve new ones (which inherit the
   * serving policy, including open when expressly chosen). Kept addresses
   * keep their sessions. If nothing remains servable the run retires so a
   * later restart can pick the network back up.
   */
  private static void rebindChangedAddresses(ProxyRun run) {
    synchronized (LanProxyService.class) {
      if (!isActiveRunLocked(run)) return;
      java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> current =
          run.bindings == null
              ? java.util.Collections.emptyMap()
              : new java.util.LinkedHashMap<>(run.bindings);
      LanPolicy policy = run.policy != null ? run.policy : readPolicy(run.appContext);
      com.deepseekharness.app.util.LanInterfacePolicy.Rebind plan =
          com.deepseekharness.app.util.LanInterfacePolicy.diff(
              com.deepseekharness.app.util.LanInterfacePolicy.resolve(
                  com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().entries(),
                  policy.global,
                  policy.exceptions),
              current.keySet());
      if (plan.gone().isEmpty() && plan.fresh().isEmpty()) return;
      java.util.Iterator<ServerSocket> held = run.servers.iterator();
      while (held.hasNext()) {
        ServerSocket ss = held.next();
        String ip = ss.getInetAddress() == null ? "" : ss.getInetAddress().getHostAddress();
        if (plan.gone().contains(ip)) {
          closeQuietly(ss);
          held.remove();
        }
      }
      if (!plan.gone().isEmpty()) {
        java.util.List<String> goneNames = new java.util.ArrayList<>();
        for (String ip : plan.gone()) {
          com.deepseekharness.app.util.LanInterfacePolicy.Binding binding = current.get(ip);
          String name =
              binding == null || binding.ifName() == null || binding.ifName().isEmpty()
                  ? "?"
                  : binding.ifName();
          if (!goneNames.contains(name)) goneNames.add(name);
        }
        java.util.Collections.sort(goneNames);
        if (com.deepseekharness.app.util.LanLogDedupe.shouldLog(
            "rebind-gone-" + run.epoch + "-" + String.join(",", goneNames),
            System.currentTimeMillis(),
            60_000L))
          log(
              com.deepseekharness.app.util.UiText.format(
                  "LAN 诊断：以下接口不再可用，已关闭相应监听：%s",
                  String.join(", ", goneNames)));
      }
      java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> merged =
          new java.util.LinkedHashMap<>();
      java.util.Map<String, java.util.List<String>> names = new java.util.LinkedHashMap<>();
      java.util.Map<String, java.util.List<String>> currentNames =
          run.hostnames == null
              ? java.util.Collections.emptyMap()
              : new java.util.LinkedHashMap<>(run.hostnames);
      for (com.deepseekharness.app.util.LanInterfacePolicy.Binding binding : plan.keep()) {
        merged.put(binding.ip(), binding);
        if (currentNames.containsKey(binding.ip())) names.put(binding.ip(), currentNames.get(binding.ip()));
      }
      java.util.List<String> fresh = new java.util.ArrayList<>();
      for (com.deepseekharness.app.util.LanInterfacePolicy.Binding binding : plan.fresh())
        fresh.add(binding.ip());
      if (!fresh.isEmpty()) {
        java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> wanted =
            new java.util.LinkedHashMap<>();
        for (com.deepseekharness.app.util.LanInterfacePolicy.Binding binding : plan.fresh())
          wanted.putIfAbsent(binding.ip(), binding);
        try {
          java.util.List<ServerSocket> added =
              com.deepseekharness.app.util.LanPortPolicy.bindEach(
                  com.deepseekharness.app.util.LanPortPolicy.preferred(
                      com.deepseekharness.app.util.AppIdentity.applicationId()),
                  fresh);
          LanPolicy rebindPolicy = run.policy != null ? run.policy : readPolicy(run.appContext);
          int index = run.workers.size();
          for (ServerSocket ss : added) {
            ss.setSoTimeout(1000);
            String ip =
                ss.getInetAddress() == null ? "" : ss.getInetAddress().getHostAddress();
            if (wanted.containsKey(ip)) {
              merged.put(ip, wanted.get(ip));
              java.util.List<String> allowed =
                  rebindPolicy.hostnames.get(wanted.get(ip).ifName());
              names.put(
                  ip,
                  allowed == null
                      ? java.util.Collections.emptyList()
                      : java.util.Collections.unmodifiableList(
                          new java.util.ArrayList<>(allowed)));
            }
            run.servers.add(ss);
            logBoundSocket(run, ss);
            final ServerSocket heldSocket = ss;
            Thread worker =
                new Thread(
                    () -> acceptOn(run, heldSocket),
                    "dsha-lan-accept-" + run.epoch + "-rebind-" + index);
            index++;
            worker.setDaemon(true);
            if (!isActiveRunLocked(run)) {
              closeQuietly(ss);
              run.servers.remove(ss);
              continue;
            }
            run.workers.add(worker);
            worker.start();
          }
        } catch (IOException | RuntimeException failed) {
          log("LAN 增量绑定失败：" + failed.getClass().getSimpleName());
        }
      }
      run.bindings = java.util.Collections.unmodifiableMap(merged);
      run.hostnames = java.util.Collections.unmodifiableMap(names);
      // A changed set may have added or removed the VPN interface; recompute
      // automatic names so swaps never linger.
      refreshAutoHostnames(run);
      if (run.servers.isEmpty()) {
        run.bound = false;
        deactivateRunLocked(run);
      }
    }
  }

  /** Accept connections on one of the run's held address:port sockets. */
  private static void acceptOn(ProxyRun run, ServerSocket ss) {
    while (isActiveRun(run)) {
      try {
        // A socket dropped by a rebind stops its worker instead of spinning on
        // a closed listener. The supervisor owns network polling now.
        if (ss.isClosed()) return;
        Socket client = ss.accept();
        client.setSoTimeout(HttpProtocol.LAN.timeoutMs);
        if (!isActiveRun(run)) {
          closeQuietly(client);
          continue;
        }
        SocketDispatch.Ticket ticket = run.dispatch.accept(client);
        if (ticket == null) continue;
        try {
          new LanConnection(ticket, run).next(true);
        } catch (Throwable rejected) {
          ticket.close();
        }
      } catch (java.net.SocketTimeoutException idle) {
        // Periodically inspect interface identity without restarting the run,
        // revoking credentials, or relying on an open Activity.
      } catch (IOException e) {
        if (isActiveRun(run))
          log(
              com.deepseekharness.app.util.UiText.format(
                  "接收连接失败：%s", e.getClass().getSimpleName()));
      } catch (RuntimeException e) {
        if (isActiveRun(run)) log("LAN 代理运行失败：" + e.getClass().getSimpleName());
      }
    }
  }

  public static void stop() {
    stop(0);
  }

  /**
   * Stop only the externally reachable listener after the user turns LAN
   * sharing off.  The local dsh BrowserAuth cookie remains in memory so the
   * loopback WebView does not become "unauthenticated" merely because the
   * optional proxy was disabled.  dsh stop/restart still uses {@link #stop()}
   * or {@link #clearDshAuth(long)} and clears that credential immediately.
   */
  public static void stopLanListener() {
    ProxyRun run;
    synchronized (LanProxyService.class) {
      LAN_TOKEN.revoke();
      run = activeRun;
      if (run != null) deactivateRunLocked(run);
    }
    if (run != null) {
      closeRunSockets(run);
      log(com.deepseekharness.app.util.UiText.text("LAN 代理已停止"));
    }
  }

  /**
   * Stop only the proxy run belonging to {@code generation}.  A controller
   * clearing an old BrowserAuth handoff uses this overload so a delayed
   * cleanup cannot tear down a newer dsh/LAN generation that has already
   * exchanged its cookie.  Generation {@code 0} retains the unconditional
   * service-shutdown behavior used by lifecycle callbacks.
   */
  public static void stop(long generation) {
    ProxyRun run;
    synchronized (LanProxyService.class) {
      run = activeRun;
      if (generation <= 0
          || run != null && run.generation == generation
          || dshAuth.generation == generation) LAN_TOKEN.revoke();
      if (generation > 0) {
        if (run == null || run.generation != generation) run = null;
        else deactivateRunLocked(run);
      } else if (run != null) {
        deactivateRunLocked(run);
      }
      // Stopping the listener is also a hard BrowserAuth boundary: an
      // old worker must not be able to resume after dsh comes back.
      if (generation <= 0 || dshAuth.generation == generation) {
        dshAuth = NO_DSH_AUTH;
      }
    }
    if (run != null) closeRunSockets(run);
    if (generation <= 0 || run != null) log(com.deepseekharness.app.util.UiText.text("LAN 代理已停止"));
  }

  public static boolean isRunning() {
    ProxyRun run = activeRun;
    return isActiveRun(run) && run.bound;
  }

  /** Explicit name for callers that need to distinguish bind success from startup in flight. */
  public static boolean isBound() {
    return isRunning();
  }

  /** The port belongs to this exact authenticated Web generation, or is unavailable. */
  public static synchronized int port(long generation) {
    ProxyRun run = activeRun;
    if (!isActiveRunLocked(run)
        || run.generation != generation
        || !hasDshAuth(generation)
        || !run.bound) return 0;
    for (ServerSocket ss : run.servers) {
      if (ss != null && ss.isBound() && !ss.isClosed()) return ss.getLocalPort();
    }
    return 0;
  }

  /**
   * Snapshot of the numeric-IP addresses currently accepting connections for
   * this generation (no credentials). The UI offers one same-port service URL
   * per address, so Wi-Fi and Tailscale peers each get a working entry.
   */
  public static synchronized java.util.List<String> boundAddresses(long generation) {
    ProxyRun run = activeRun;
    java.util.List<String> addresses = new java.util.ArrayList<>();
    if (!isActiveRunLocked(run)
        || run.generation != generation
        || !hasDshAuth(generation)
        || !run.bound) return addresses;
    for (ServerSocket ss : run.servers) {
      if (ss == null || !ss.isBound() || ss.isClosed() || ss.getInetAddress() == null) continue;
      String host = ss.getInetAddress().getHostAddress();
      if (host != null && !host.isEmpty() && !addresses.contains(host)) addresses.add(host);
    }
    return addresses;
  }

  public static synchronized int port() {
    return activeRun == null ? 0 : port(activeRun.generation);
  }

  /** UI may reveal the existing credential only for a currently held authenticated listener. */
  public static synchronized String boundLanToken(long generation) {
    String token = LAN_TOKEN.current();
    return port(generation) > 0 && isValidLanToken(token) ? token : "";
  }

  /**
   * Snapshot of bound address to effective serving mode (e.g. {@code PASSWORD}),
   * so the UI can explain scope and inheritance per interface. Empty unless the
   * listener is currently held for this generation.
   */
  public static synchronized java.util.Map<String, String> boundModes(long generation) {
    java.util.Map<String, String> modes = new java.util.LinkedHashMap<>();
    ProxyRun run = activeRun;
    if (!isActiveRunLocked(run)
        || run.generation != generation
        || !hasDshAuth(generation)
        || !run.bound
        || run.bindings == null) return modes;
    for (java.util.Map.Entry<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> entry :
        run.bindings.entrySet()) {
      if (entry.getValue() != null && entry.getValue().mode() != null)
        modes.put(entry.getKey(), entry.getValue().mode().name());
    }
    return modes;
  }

  /**
   * Snapshot of bound address to owning interface name (e.g. {@code tun0}),
   * for per-interface exception editing. Empty unless the listener is held.
   */
  public static synchronized java.util.Map<String, String> boundInterfaces(long generation) {
    java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
    ProxyRun run = activeRun;
    if (!isActiveRunLocked(run)
        || run.generation != generation
        || !hasDshAuth(generation)
        || !run.bound
        || run.bindings == null) return names;
    for (java.util.Map.Entry<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> entry :
        run.bindings.entrySet()) {
      if (entry.getValue() != null && entry.getValue().ifName() != null)
        names.put(entry.getKey(), entry.getValue().ifName());
    }
    return names;
  }

  private static boolean isActiveRun(ProxyRun run) {
    return run != null && run.active && activeRun == run;
  }

  private static boolean isActiveRunLocked(ProxyRun run) {
    return run != null && run.active && activeRun == run;
  }

  private static void deactivateRunLocked(ProxyRun run) {
    if (run == null) return;
    if (activeRun == run) activeRun = null;
    run.active = false;
    for (ServerSocket ss : run.servers) closeQuietly(ss);
    run.servers.clear();
    run.bound = false;
    if (run.acceptThread != null) run.acceptThread.interrupt();
    for (Thread worker : run.workers) worker.interrupt();
    run.workers.clear();
    run.dispatch.close();
  }

  private static void closeRunSockets(ProxyRun run) {
    if (run == null) return;
    synchronized (LanProxyService.class) {
      for (ServerSocket ss : run.servers) closeQuietly(ss);
      run.servers.clear();
      run.bound = false;
    }
    run.dispatch.close();
  }

  /** 有限连接的各阶段转交所有权；流式正文不会占满短请求线程。 */
  private static final class LanConnection {
    final SocketDispatch.Ticket owner;
    final ProxyRun run;
    final InputStream in;
    final OutputStream out;
    boolean headOnly;

    LanConnection(SocketDispatch.Ticket owner, ProxyRun run) throws IOException {
      this.owner = owner;
      this.run = run;
      in = new java.io.BufferedInputStream(owner.socket.getInputStream(), 8192);
      out = owner.socket.getOutputStream();
    }

    void next(boolean first) {
      if (!isActiveRun(run) || owner.ended()) {
        owner.close();
        return;
      }
      long until =
          first
              ? owner.acceptedAt + HttpProtocol.LAN.timeoutMs * 1000000L
              : HttpProtocol.deadline(HttpProtocol.LAN.timeoutMs);
      if (!run.dispatch.read(owner, () -> read(until, first))) owner.close();
    }

    void fail(int status) {
      fail(
          status, com.deepseekharness.app.util.LanFailureResponse.forStatus(status), "refusal");
    }

    void fail(int status, com.deepseekharness.app.util.LanFailureResponse.Reason reason) {
      fail(status, reason, "refusal");
    }

    /**
     * @param branch the serving lane that refused, when known ({@code request}
     *     for the short lane, {@code stream} for the request-side long lane,
     *     {@code handoff} for the response-side stream handoff); {@code
     *     refusal} otherwise. The branch is diagnostic only and never changes
     *     the fixed failure response.
     */
    void fail(
        int status, com.deepseekharness.app.util.LanFailureResponse.Reason reason, String branch) {
      // Counters and the debug-only logcat line carry status, reason and
      // branch; the client-visible response is unchanged (safe status, fixed
      // reason header, no request details).
      String name = reason == null ? null : reason.name();
      com.deepseekharness.app.util.LanRefusalCounters.count(status, name, branch);
      LanRefusalLog.record(status, name, branch);
      try {
        com.deepseekharness.app.util.LanFailureResponse.write(out, status, reason, headOnly);
      } catch (IOException ignored) {
      } finally {
        owner.close();
      }
    }

    void read(long until, boolean first) {
      try {
        if (!isActiveRun(run)) {
          owner.close();
          return;
        }
        HttpProtocol.Head request =
            HttpProtocol.readHead(in, owner.socket, HttpProtocol.LAN, until, true);
        if (request == null) {
          owner.close();
          return;
        }
        headOnly = request.method.equals("HEAD");
        boolean websocket = request.websocketRequest();
        String localIp =
            owner.socket.getLocalAddress() == null
                ? ""
                : owner.socket.getLocalAddress().getHostAddress();
        java.util.Map<String, com.deepseekharness.app.util.LanInterfacePolicy.Binding> bindings =
            run.bindings;
        java.util.Map<String, java.util.List<String>> hostnames = run.hostnames;
        java.util.List<String> manual =
            bindings != null && hostnames != null && hostnames.containsKey(localIp)
                ? hostnames.get(localIp)
                : java.util.Collections.emptyList();
        // Automatic Tailscale self-names union under the manual rules; modes
        // and revocation semantics are untouched by the merge.
        java.util.Map<String, java.util.List<String>> automatic = run.autoHostnames;
        java.util.List<String> allowedNames =
            com.deepseekharness.app.util.LanTailscaleNames.union(
                manual,
                automatic == null ? null : automatic.get(localIp));
        if (!LanRequestOrigin.allowed(
            request.values("Host"),
            request.values("Origin"),
            request.values("Sec-Fetch-Site"),
            localIp,
            owner.socket.getLocalPort(),
            websocket,
            allowedNames)) {
          fail(403);
          return;
        }
        // The serving mode follows the LOCAL address that accepted this
        // socket; a client-declared Host or Origin never selects it. An
        // unknown local address fails closed instead of guessing a policy.
        com.deepseekharness.app.util.LanInterfacePolicy.Binding binding =
            run.bindings == null ? null : run.bindings.get(localIp);
        com.deepseekharness.app.util.LanMode mode =
            binding == null
                ? null
                : binding.mode();
        if (mode == null) {
          fail(503, com.deepseekharness.app.util.LanFailureResponse.Reason.TOKEN_UNAVAILABLE);
          return;
        }
        String ip =
            owner.socket.getInetAddress() == null
                ? ""
                : owner.socket.getInetAddress().getHostAddress();
        if (shouldLogConn(ip)) log(com.deepseekharness.app.util.UiText.format("连接来自 %s", ip));
        String token = LAN_TOKEN.current();
        // Passwordless interfaces skip LAN authentication entirely: no session
        // cookie is minted, accepted or required here, so nothing issued while
        // serving an open interface can ever authorize a password-gated one
        // (and there is nothing to revoke). Host/origin checks above still
        // apply, backend privacy is unchanged, and pairing is never created
        // without a password bootstrap.
        if (!LanAuth.sessionOk(request.raw(), token)
            && mode != com.deepseekharness.app.util.LanMode.OPEN) {
          // Remembered device pairing: a valid pair cookie is exchanged for a
          // fresh session cookie without a new password prompt. The pair
          // cookie never authorizes the request itself and never reaches the
          // backend; only the fresh session cookie does.
          String pair =
              LanAuth.cookieValue(request.raw(), LanAuth.COOKIE_PAIR);
          if (pair != null
              && com.deepseekharness.app.util.LanDevicePairing.verify(
                  run.pairings, pair, System.currentTimeMillis())) {
            try {
              synchronized (LanProxyService.class) {
                if (isActiveRunLocked(run) && token.equals(LAN_TOKEN.current()))
                  writeLanRedirect(out, token, request.target, run.rememberDevices, null);
              }
            } finally {
              owner.close();
            }
            return;
          }
          // Bound expensive password checks as well as online guessing per peer.
          if (!request.value("Authorization").isEmpty() && !run.loginThrottle.acquire(ip)) {
            fail(429, com.deepseekharness.app.util.LanFailureResponse.Reason.LOGIN_RATE_LIMIT);
            return;
          }
          if (!LanAuth.passwordOk(request.raw(), run.passwordVerifier)) {
            fail(401, com.deepseekharness.app.util.LanFailureResponse.Reason.TOKEN_INVALID);
            return;
          }
          run.loginThrottle.success(ip);
          try {
            synchronized (LanProxyService.class) {
              if (!isActiveRunLocked(run) || !token.equals(LAN_TOKEN.current())) return;
              String pairSecret = null;
              if (run.rememberDevices) pairSecret = pairDeviceLocked(run);
              writeLanRedirect(out, token, request.target, run.rememberDevices, pairSecret);
            }
          } finally {
            owner.close();
          }
          return;
        }
        AuthSnapshot auth = snapshotDshAuth(run);
        if (auth == null) {
          fail(503, com.deepseekharness.app.util.LanFailureResponse.Reason.BACKEND_AUTH_NOT_READY);
          return;
        }
        Exchange exchange = new Exchange(this, request, auth, websocket);
        boolean stream =
            request.requestBody().streaming()
                || websocket
                || request.value("Accept").toLowerCase(Locale.ROOT).contains("text/event-stream");
        if (stream) {
          if (!run.dispatch.stream(owner, () -> exchange.serve(true)))
            fail(
                503,
                com.deepseekharness.app.util.LanFailureResponse.Reason.PROXY_BUSY,
                "stream");
        } else if (!run.dispatch.request(owner, () -> exchange.serve(false)))
          fail(
              503,
              com.deepseekharness.app.util.LanFailureResponse.Reason.PROXY_BUSY,
              "request");
      } catch (java.net.SocketTimeoutException timeout) {
        // A keep-alive idle timeout is not a request and must not leave an
        // unsolicited 408 for a browser racing to reuse this connection.
        if (first) fail(408);
        else owner.close();
      } catch (HttpProtocol.Failure invalid) {
        fail(invalid.status);
      } catch (IOException error) {
        owner.close();
      }
    }
  }

  private static final class Exchange {
    final LanConnection client;
    final HttpProtocol.Head request;
    final AuthSnapshot auth;
    final boolean websocket;
    Socket back;
    InputStream bin;
    OutputStream bout;
    boolean responseStarted;

    Exchange(
        LanConnection client, HttpProtocol.Head request, AuthSnapshot auth, boolean websocket) {
      this.client = client;
      this.request = request;
      this.auth = auth;
      this.websocket = websocket;
    }

    void serve(boolean longLane) {
      try {
        if (!isActiveRun(client.run) || client.owner.ended()) {
          client.owner.close();
          return;
        }
        back = new Socket();
        client.owner.attach(back);
        back.setSoTimeout(HttpProtocol.BODY_IDLE_MS);
        client.owner.socket.setSoTimeout(HttpProtocol.BODY_IDLE_MS);
        back.connect(new InetSocketAddress("127.0.0.1", client.run.backendPort), 5000);
        bin = new java.io.BufferedInputStream(back.getInputStream(), 8192);
        bout = back.getOutputStream();
        // 保留已有代次/鉴权写入临界区；逐跳头在注入本轮内部 Cookie 之前处理。
        String forwarded =
            writeCurrentRequest(client.run, auth, request.forwarded(websocket, !websocket), bout);
        if (forwarded == null) {
          client.fail(
              503, com.deepseekharness.app.util.LanFailureResponse.Reason.BACKEND_AUTH_NOT_READY);
          return;
        }
        if (request.value("Expect").equalsIgnoreCase("100-continue")) {
          client.out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
          client.out.flush();
        }
        HttpProtocol.copyBody(request.requestBody(), client.in, bout);
        long until = HttpProtocol.deadline(HttpProtocol.BODY_IDLE_MS);
        HttpProtocol.Head response;
        int interim = 0;
        while (true) {
          response = HttpProtocol.readHead(bin, back, HttpProtocol.LAN, until, false);
          if (response == null) throw new IOException("HTTP_BACKEND_EOF");
          if (response.status >= 200 || response.status == 101) break;
          if (++interim > 8) throw new IOException("HTTP_TOO_MANY_INFORMATIONAL");
          response.responseBody(request);
          client.out.write(
              rewriteResponse(response.forwarded(false, false), client.run.backendPort)
                  .getBytes(StandardCharsets.ISO_8859_1));
          client.out.flush();
        }
        HttpProtocol.Body body = response.responseBody(request);
        // A route-level denial is not proof that BrowserAuth itself expired.
        // Keep the backend's denial intact; every subsequent request still has
        // to pass the current run and backend's own authentication checks.
        boolean persistent =
            !request.close()
                && body.kind != HttpProtocol.Kind.CLOSE
                && body.kind != HttpProtocol.Kind.UPGRADE;
        String head =
            rewriteResponse(
                response.forwarded(body.kind == HttpProtocol.Kind.UPGRADE, !persistent),
                client.run.backendPort);
        boolean eventStream =
            response.value("Content-Type").toLowerCase(Locale.ROOT).startsWith("text/event-stream");
        if (!longLane && (body.streaming() || eventStream)) {
          if (!client.run.dispatch.stream(
              client.owner, () -> transfer(body, head, persistent, eventStream)))
            client.fail(
                503,
                com.deepseekharness.app.util.LanFailureResponse.Reason.PROXY_BUSY,
                "handoff");
          return;
        }
        transfer(body, head, persistent, eventStream);
      } catch (HttpProtocol.Failure invalid) {
        if (!responseStarted) client.fail(invalid.status == 400 ? 400 : 502);
        else client.owner.close();
      } catch (IOException error) {
        if (!responseStarted) client.fail(502);
        else client.owner.close();
      }
    }

    void transfer(HttpProtocol.Body body, String head, boolean persistent, boolean eventStream) {
      try {
        if (!isActiveRun(client.run) || client.owner.ended()) {
          client.owner.close();
          return;
        }
        back.setSoTimeout(eventStream ? 0 : HttpProtocol.BODY_IDLE_MS);
        responseStarted = true;
        client.out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        client.out.flush();
        if (body.kind == HttpProtocol.Kind.UPGRADE) {
          tunnel();
          return;
        }
        HttpProtocol.copyBody(body, bin, client.out);
        client.owner.detach(back);
        if (persistent) client.next(false);
        else client.owner.close();
      } catch (IOException failure) {
        client.owner.close();
      }
    }

    void tunnel() throws IOException {
      client.owner.socket.setSoTimeout(0);
      back.setSoTimeout(0);
      client.owner.socket.setKeepAlive(true);
      back.setKeepAlive(true);
      java.util.concurrent.Future<?> up =
          client.run.dispatch.pump(
              client.owner,
              () -> {
                try {
                  HttpProtocol.copyToEnd(client.in, bout);
                  back.shutdownOutput();
                } catch (IOException failure) {
                  client.owner.close();
                }
              });
      try {
        HttpProtocol.copyToEnd(bin, client.out);
        client.owner.socket.shutdownOutput();
        try {
          up.get(3000, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException ignored) {
        } catch (java.util.concurrent.ExecutionException failure) {
          client.owner.close();
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      } finally {
        client.owner.close();
        up.cancel(true);
      }
    }
  }

  /**
   * 仅返回计数，不包含请求、地址或鉴权资料。拒绝按原因（dialect
   * LanFailureResponse Reason）与按 dispatch 通道分别计数，便于把一次 503
   * 归因到饱和、未就绪或越权，而不是猜测。
   */
  public static java.util.Map<String, Long> resourceMetrics() {
    ProxyRun run = activeRun;
    java.util.Map<String, Long> out = new java.util.LinkedHashMap<>();
    if (run != null) out.putAll(run.dispatch.metrics());
    for (java.util.Map.Entry<String, Long> entry :
        com.deepseekharness.app.util.LanRefusalCounters.snapshot().entrySet())
      out.put("refused_" + entry.getKey(), entry.getValue());
    // Snapshot keys carry no prefix; the "refused_" prefix here keeps every
    // refusal counter namespaced inside the shared metrics map.
    return java.util.Collections.unmodifiableMap(out);
  }

  /**
   * Write an authenticated request only if this handler still owns the
   * current listener and BrowserAuth snapshot.  Returning null is a
   * fail-closed state transition, never a signal to forward without cookie.
   */
  private static String writeCurrentRequest(
      ProxyRun run, AuthSnapshot snapshot, String head, OutputStream out) throws IOException {
    synchronized (LanProxyService.class) {
      if (!isCurrentDshAuth(run, snapshot)) return null;
      String forwarded = rewriteRequest(head, run.backendPort, snapshot.state.cookie);
      if (forwarded.isEmpty()) return null;
      out.write(forwarded.getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
      return forwarded;
    }
  }

  /**
   * Create a per-device pairing from this password bootstrap. Only the salted
   * hash is persisted (never the secret); the secret is returned once for the
   * pair cookie. Callers must hold the class monitor.
   */
  private static String pairDeviceLocked(ProxyRun run) {
    try {
      com.deepseekharness.app.util.LanDevicePairing.Created created =
          com.deepseekharness.app.util.LanDevicePairing.create(
              RANDOM, System.currentTimeMillis());
      java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> copy =
          new java.util.LinkedHashMap<>(run.pairings);
      copy.put(created.device.id, created.device);
      java.util.Map<String, com.deepseekharness.app.util.LanDevicePairing.Device> pruned =
          com.deepseekharness.app.util.LanDevicePairing.prune(copy, System.currentTimeMillis());
      if (!pruned.containsKey(created.device.id)) return null;
      run.pairings = pruned;
      savePairings(run.appContext, pruned);
      return created.presented;
    } catch (RuntimeException rejected) {
      return null;
    }
  }

  private static void writeLanRedirect(
      OutputStream out, String token, String target, boolean persistent, String pairSecret)
      throws IOException {
    if (!isValidLanToken(token)) {
      com.deepseekharness.app.util.LanFailureResponse.write(
          out,
          503,
          com.deepseekharness.app.util.LanFailureResponse.Reason.TOKEN_UNAVAILABLE,
          false);
      return;
    }
    String cookie =
        com.deepseekharness.app.util.LanCookieHeader.build(
            LanAuth.COOKIE_NAME, token, persistent);
    if (cookie.isEmpty()) {
      com.deepseekharness.app.util.LanFailureResponse.write(
          out,
          503,
          com.deepseekharness.app.util.LanFailureResponse.Reason.TOKEN_UNAVAILABLE,
          false);
      return;
    }
    StringBuilder response =
        new StringBuilder("HTTP/1.1 303 See Other\r\n")
            .append("Location: ")
            .append(LanAuth.cleanRedirectTarget(target))
            .append("\r\nCache-Control: no-store\r\n")
            .append("Referrer-Policy: no-referrer\r\n")
            .append("Set-Cookie: ")
            .append(cookie)
            .append("\r\n");
    String pairCookie =
        com.deepseekharness.app.util.LanCookieHeader.pair(LanAuth.COOKIE_PAIR, pairSecret);
    if (!pairCookie.isEmpty()) {
      response.append("Set-Cookie: ").append(pairCookie).append("\r\n");
    }
    response.append("Content-Length: 0\r\nConnection: close\r\n\r\n");
    out.write(response.toString().getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
  }

  /** Rewrite all browser-controlled authority/cookie fields for loopback. */
  static String rewriteRequest(String head, int backend, String dshCookie) {
    // This helper is intentionally fail-closed too.  The handler already
    // has a generation-bound snapshot, but no caller should ever be able
    // to turn an absent/invalid BrowserAuth cookie into a raw backend
    // request by using the rewrite helper directly.
    if (head == null || !isValidDshCookie(dshCookie)) return "";
    StringBuilder result = new StringBuilder();
    boolean first = true;
    boolean host = false;
    boolean origin = false;
    boolean secFetchSite = false;
    boolean cookieAdded = false;
    for (String line : head.split("\\r?\\n", -1)) {
      if (line.isEmpty()) {
        // Browser navigation requests may omit these fields. Add their
        // loopback equivalents so dsh never sees an ambiguous origin.
        if (!host) {
          result.append("Host: 127.0.0.1:").append(backend).append("\r\n");
          host = true;
        }
        if (!origin) {
          result.append("Origin: http://127.0.0.1:").append(backend).append("\r\n");
          origin = true;
        }
        if (!secFetchSite) {
          result.append("Sec-Fetch-Site: same-origin\r\n");
          secFetchSite = true;
        }
        if (!cookieAdded && isValidDshCookie(dshCookie)) {
          result.append("Cookie: ").append(dshCookie).append("\r\n");
          cookieAdded = true;
        }
        result.append("\r\n");
        continue;
      }
      if (first) {
        result.append(LanAuth.stripTokenFromRequestLine(line)).append("\r\n");
        first = false;
        continue;
      }
      int colon = line.indexOf(':');
      String key = colon > 0 ? line.substring(0, colon).trim() : "";
      String lower = key.toLowerCase(Locale.ROOT);
      if (lower.equals("host")) {
        result.append("Host: 127.0.0.1:").append(backend).append("\r\n");
        host = true;
      } else if (lower.equals("origin")) {
        result.append("Origin: http://127.0.0.1:").append(backend).append("\r\n");
        origin = true;
      } else if (lower.equals("sec-fetch-site")) {
        result.append("Sec-Fetch-Site: same-origin\r\n");
        secFetchSite = true;
      } else if (lower.equals("referer")
          || lower.equals("cookie")
          || lower.equals("authorization")
          || (lower.contains("dsha") && lower.contains("token"))) {
        // Never pass a LAN credential, a stale external cookie, or a
        // similarly named compatibility header to dsh.
      } else {
        result.append(line).append("\r\n");
      }
    }
    if (!host) {
      // Host belongs after the request line.  Inserting at offset zero
      // would turn it into the first line and make the request invalid.
      int firstBreak = result.indexOf("\r\n");
      String hostLine = "Host: 127.0.0.1:" + backend + "\r\n";
      if (firstBreak >= 0) result.insert(firstBreak + 2, hostLine);
      else result.insert(0, hostLine);
    }
    if (!cookieAdded && isValidDshCookie(dshCookie)) {
      int end = result.lastIndexOf("\r\n\r\n");
      if (end >= 0) result.insert(end, "Cookie: " + dshCookie + "\r\n");
    }
    // 归一化结尾（与 rewriteResponse 相同）：split(-1) 会给请求头后多留一个 \r\n，
    // 对 GET 无影响，但对 POST 会把正文顶错位（Content-Length 少算 2 字节）→ dsh 400。
    // 恰好保留一个空行分隔，正文从正确偏移开始。
    String out = result.toString();
    while (out.endsWith("\r\n")) out = out.substring(0, out.length() - 2);
    return out + "\r\n\r\n";
  }

  /** Drop backend cookies and rewrite redirects so dsh credentials stay internal. */
  static String rewriteResponse(String head) {
    return rewriteResponse(head, backendPort);
  }

  private static String rewriteResponse(String head, int responseBackendPort) {
    StringBuilder result = new StringBuilder();
    // 注意：split 默认限位会把「头与正文之间的空行」这个末尾空串也删掉（少了 \r\n\r\n），
    // 而 -1 又会多留一个空串（多了 \r\n）。两者都会让客户端解析失败 ——
    // 这里用 -1 处理后统一归一化结尾：剥掉多余 CRLF，恰好保留一个空行分隔。
    for (String line : head.split("\\r?\\n", -1)) {
      if (line.isEmpty()) {
        result.append("\r\n");
        continue;
      }
      int colon = line.indexOf(':');
      String key = colon > 0 ? line.substring(0, colon).trim() : "";
      if (key.equalsIgnoreCase("Set-Cookie")
          || key.equalsIgnoreCase("Set-Cookie2")
          || key.equalsIgnoreCase("Authorization")
          || key.equalsIgnoreCase("Proxy-Authorization")
          || key.equalsIgnoreCase("X-Dsha-Token")
          || key.equalsIgnoreCase("X-Token")
          || key.toLowerCase(Locale.ROOT).startsWith("dsh-auth-")) continue;
      // The LAN endpoint is a same-origin proxy.  Do not expose a
      // permissive backend CORS policy (especially "*") to a browser;
      // keeping it would invite callers to treat the proxy as a
      // cross-origin API and would be misleading once credentials are
      // involved.
      if (key.equalsIgnoreCase("Access-Control-Allow-Origin")
          || key.equalsIgnoreCase("Access-Control-Allow-Credentials")
          || key.equalsIgnoreCase("Access-Control-Allow-Headers")
          || key.equalsIgnoreCase("Access-Control-Allow-Methods")) continue;
      if (key.equalsIgnoreCase("Location")) {
        String value = line.substring(colon + 1).trim();
        // Drop the backend authority, leaving the original path's
        // leading slash intact. Replacing the authority with "/"
        // would turn "/?x=1" into "//?x=1".
        value = value.replace("http://127.0.0.1:" + responseBackendPort, "");
        value = value.replace("http://localhost:" + responseBackendPort, "");
        value = LanAuth.stripTokenFromUrl(value);
        result.append("Location: ").append(value).append("\r\n");
      } else {
        result.append(line).append("\r\n");
      }
    }
    String out = result.toString();
    // 归一化结尾：多余的 CRLF 会让 chunked 正文首行解析成空十六进制长度
    while (out.endsWith("\r\n")) out = out.substring(0, out.length() - 2);
    return out + "\r\n\r\n";
  }

  private static boolean shouldLogConn(String ip) {
    long now = System.currentTimeMillis();
    Long previous = lastConnLog.get(ip);
    if (previous != null && now - previous < 60000) return false;
    if (lastConnLog.size() > 256) lastConnLog.clear();
    lastConnLog.put(ip, now);
    return true;
  }

  private static void log(String message) {
    // The same line is sent to logcat and the persistent diagnostic file.
    // Sanitize once at this boundary so future call sites cannot leak a
    // BrowserAuth/LAN credential through either sink.
    message = SensitiveData.redact(message);
    Log.i(TAG, message);
    if (logPath.isEmpty()) return;
    synchronized (LOG_LOCK) {
      try (java.io.FileOutputStream out = new java.io.FileOutputStream(logPath, true)) {
        out.write((message + "\n").getBytes(StandardCharsets.UTF_8));
      } catch (Throwable ignored) {
      }
    }
  }

  private static void closeQuietly(Socket socket) {
    try {
      if (socket != null) socket.close();
    } catch (IOException ignored) {
    }
  }

  private static void closeQuietly(ServerSocket socket) {
    try {
      if (socket != null) socket.close();
    } catch (IOException ignored) {
    }
  }
}
