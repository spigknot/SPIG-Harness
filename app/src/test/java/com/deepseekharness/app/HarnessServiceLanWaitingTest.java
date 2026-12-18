package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import com.deepseekharness.app.bridge.LocalNetworkAccess;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.runtime.ProotBootstrap;
import com.deepseekharness.app.util.Constants;
import com.deepseekharness.app.util.LanAccessPresentation;
import com.deepseekharness.app.util.LanAddressPolicy;
import com.deepseekharness.app.util.LanPassword;
import com.deepseekharness.app.util.WebLifecycle;
import com.deepseekharness.app.util.WebStartProtection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;

/**
 * Parecer externo H6 (só diagnóstico, sem aparelho, sem mudar produção): entre o start
 * gen1 e o auth, com LAN ligada, o fluxo REAL (keepalive → ensureLanListening) não abre
 * listener sem cookie (ausência ≠ falha); a apresentação sinaliza aguardando backend
 * (WAITING_AUTH); após o auth o listener abre pelo mesmo fluxo; backend morto responde
 * 502 backend-unreachable (falha), nunca confundido com espera.
 */
@org.junit.Ignore("LAN_UNSAFE_HOST_BIND: indirect service start uses real interfaces")
@RunWith(HarnessServiceLanWaitingTest.NoApkRunner.class)
@Config(
    sdk = 34,
    manifest = Config.NONE,
    application = HarnessServiceLanWaitingTest.App.class,
    shadows = {
      HarnessServiceLanWaitingTest.Controller.class,
      HarnessServiceLanWaitingTest.Bridge.class,
      HarnessServiceLanWaitingTest.Log.class
    })
@LooperMode(LooperMode.Mode.PAUSED)
public final class HarnessServiceLanWaitingTest {
  public static final class NoApkRunner extends RobolectricTestRunner {
    public NoApkRunner(Class<?> type) throws org.junit.runners.model.InitializationError {
      super(type);
    }

    @Override
    protected java.util.Properties getBuildSystemApiProperties() {
      return new java.util.Properties();
    }
  }

  public static final class App extends DshaApp {
    @Override
    public void onCreate() {
      RuntimeTasks.initialize(this);
    }
  }

  @Implements(value = HttpShellService.class, isInAndroidSdk = false)
  public static final class Bridge {
    @Implementation
    protected static HttpShellService.Lease acquire(Context context) {
      return null;
    }
  }

  @Implements(value = com.deepseekharness.app.core.DiagnosticLog.class, isInAndroidSdk = false)
  public static final class Log {
    static final java.util.List<String> entries = new java.util.ArrayList<>();

    @Implementation
    protected static void record(Context context, String stage, String message) {
      entries.add(stage + " " + message);
    }
  }

  @Implements(value = HarnessController.class, isInAndroidSdk = false)
  public static final class Controller {
    static HarnessController value;
    static WebLifecycle lifecycle;
    static WebStartProtection protection;
    static boolean demand = true;
    static boolean unresolved;
    static int webPort;
    static ProotBootstrap boot;

    @Implementation
    protected static HarnessController get(Context context) {
      return value;
    }

    @Implementation
    protected WebStartProtection webStartProtection() {
      return protection;
    }

    @Implementation
    protected boolean requiresRuntimeProtection() {
      return demand || unresolved || lifecycle.isStarting() || lifecycle.isStopping();
    }

    @Implementation
    protected boolean isUserStopped() {
      return lifecycle.isUserStopped();
    }

    @Implementation
    protected boolean isStopping() {
      return lifecycle.isStopping();
    }

    @Implementation
    protected boolean isStarting() {
      return lifecycle.isStarting();
    }

    @Implementation
    protected boolean isRestartBlocked() {
      return false;
    }

    @Implementation
    protected boolean isRestoringWebSession() {
      return false;
    }

    @Implementation
    protected boolean needsWebSessionRestore() {
      return false;
    }

    @Implementation
    protected boolean hasUnresolvedWebSession() {
      return unresolved;
    }

    @Implementation
    protected boolean canAutoRestart() {
      return true;
    }

    @Implementation
    protected boolean isEnvironmentReady() {
      return true;
    }

    @Implementation
    protected long getWebGeneration() {
      return lifecycle.generation();
    }

    @Implementation
    protected String getWebAuthUrl() {
      return "";
    }

    @Implementation
    protected int getWebPort() {
      return webPort;
    }

    @Implementation
    protected ProotBootstrap proot() {
      return boot;
    }

    @Implementation
    protected ConfigStore config() {
      return new ConfigStore(RuntimeEnvironment.getApplication());
    }

    @Implementation
    protected void restoreRunningWebSession(Runnable completed) {
      if (completed != null) completed.run();
    }

    @Implementation
    protected void requestWebSessionRecheck(Runnable completed) {
      if (completed != null) completed.run();
    }

    @Implementation
    protected void reportWebHealth(long generation, boolean healthy) {}

    @Implementation
    protected void refreshRecoveredWebSession() {}

    @Implementation
    protected boolean restartWebAutomatically(
        long expectedGeneration, java.util.function.Consumer<String> status) {
      return false;
    }
  }

  private App app;
  private org.robolectric.android.controller.ServiceController<HarnessService> service;

  private ConfigStore config() {
    return new ConfigStore(app);
  }

  private void ensureLanListening() throws Exception {
    java.lang.reflect.Method m =
        HarnessService.class.getDeclaredMethod("ensureLanListening");
    m.setAccessible(true);
    m.invoke(service.get());
  }

  private static String basic(String user, String password) {
    return "Authorization: Basic "
        + Base64.getEncoder()
            .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8))
        + "\r\n";
  }

  private static String readAll(Socket socket) throws Exception {
    socket.setSoTimeout(5000);
    java.io.InputStream in = socket.getInputStream();
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    int read;
    try {
      while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    } catch (java.net.SocketTimeoutException expectedEnd) {
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private static String boundHost(long generation) throws Exception {
    // Never loopback: SHARED_PORT listeners are per-address; 127.0.0.1:port may
    // belong to an unrelated local process (fixture must use a real bound address).
    java.util.List<String> bound = LanProxyService.boundAddresses(generation);
    assertFalse("listener must hold a real bound address", bound.isEmpty());
    return bound.get(0);
  }

  private static String lanLogin(long generation, int port, String password) throws Exception {
    String host = boundHost(generation);
    try (Socket socket = new Socket(InetAddress.getByName(host), port)) {
      String request =
          "GET / HTTP/1.1\r\nHost: "
              + com.deepseekharness.app.util.LanAddressPolicy.bracket(host)
              + ":"
              + port
              + "\r\n"
              + basic("dsha", password)
              + "Connection: close\r\n\r\n";
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      return readAll(socket);
    }
  }

  private static String lanGet(long generation, int port, String cookie) throws Exception {
    String host = boundHost(generation);
    try (Socket socket = new Socket(InetAddress.getByName(host), port)) {
      String request =
          "GET / HTTP/1.1\r\nHost: "
              + com.deepseekharness.app.util.LanAddressPolicy.bracket(host)
              + ":"
              + port
              + "\r\nCookie: dsha_lan="
              + cookie
              + "\r\nConnection: close\r\n\r\n";
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      return readAll(socket);
    }
  }

  private static String sessionCookie(String loginResponse) {
    for (String line : loginResponse.split("\r\n")) {
      // O servidor sempre emite exatamente "Set-Cookie:" (writeLanRedirect).
      if (line.startsWith("Set-Cookie:")) {
        String value = line.substring(11).trim();
        if (value.startsWith("dsha_lan=")) {
          int end = value.indexOf(';');
          return end < 0 ? value.substring(9) : value.substring(9, end);
        }
      }
    }
    return "";
  }

  private int deadBackendPort() throws Exception {
    ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
    int port = probe.getLocalPort();
    probe.close();
    return port;
  }

  private static boolean awaitBound(long generation, long timeoutMs) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      if (LanProxyService.isBound() && LanProxyService.port(generation) > 0) return true;
      Thread.sleep(100);
    }
    return LanProxyService.isBound() && LanProxyService.port(generation) > 0;
  }

  private LanAccessPresentation lanAccess() {
    App application = app;
    boolean permission = LocalNetworkAccess.granted(application);
    long generation = Controller.lifecycle.generation();
    boolean authenticated = LanProxyService.hasDshAuth(generation);
    int port = LanProxyService.port(generation);
    LanAddressPolicy.Discovery discovery =
        new LanAddressPolicy.Discovery(
            List.of("192.168.7.7"),
            java.util.List.of(),
            LanAddressPolicy.Failure.NONE);
    return LanAccessPresentation.capture(
        new ConfigStore(application).isLanMode(),
        permission,
        generation,
        authenticated,
        port,
        discovery,
        List.of("192.168.7.7"));
  }

  @Before
  public void prepare() throws Exception {
    app = (App) RuntimeEnvironment.getApplication();
    app.getApplicationInfo().nativeLibraryDir = app.getFilesDir().getAbsolutePath();
    Log.entries.clear();
    LanProxyService.stop();
    LanProxyService.clearDshAuth(0);
    Controller.value = Shadow.newInstanceOf(HarnessController.class);
    Controller.lifecycle = new WebLifecycle();
    Controller.protection =
        new WebStartProtection(Controller.lifecycle, android.os.SystemClock::elapsedRealtime);
    Controller.demand = false;
    Controller.unresolved = false;
    Controller.webPort = 9;
    Controller.boot = new ProotBootstrap(app);
    Context ctx = app;
    ctx.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(LanPassword.PREF_KEY, LanPassword.create("secret123"))
        .putBoolean(com.deepseekharness.app.util.Constants.KEY_BACKGROUND_START_ON_BOOT, true)
        .putBoolean(
            com.deepseekharness.app.util.Constants.KEY_BACKGROUND_BOOT_ARMED, true)
        .commit();
    config().setLanMode(true);
    config().setWelcomed(true);
    service = Robolectric.buildService(HarnessService.class).create();
    service.get().onStartCommand(
        new Intent(app, HarnessService.class).setAction(HarnessService.ACTION_BOOT), 0, 1);
  }

  @After
  public void close() {
    Controller.protection.cancelAll();
    if (service != null) service.destroy();
    ShadowLooper.shadowMainLooper().idle();
    LanProxyService.stop();
    LanProxyService.clearDshAuth(0);
  }

  @Test
  public void openProxySignalsWaitingBetweenStartAndAuth() throws Exception {
    // Start gen1 admitido, ainda sem auth: o fluxo real não abre listener (ausência,
    // não falha) e a apresentação sinaliza aguardando backend.
    long generation = Controller.lifecycle.beginStart(false, false);
    assertEquals(1, generation);
    ensureLanListening();
    assertFalse(LanProxyService.isBound());
    assertEquals(0, LanProxyService.port(generation));
    LanAccessPresentation access = lanAccess();
    assertEquals(LanAccessPresentation.State.WAITING_AUTH, access.state);
    assertEquals(generation, access.generation);
    Controller.lifecycle.finishStart(generation);
  }

  @Test
  public void realFlowBindsListenerOnceAuthenticated() throws Exception {
    long generation = Controller.lifecycle.beginStart(false, false);
    Controller.webPort = deadBackendPort();
    assertTrue(LanProxyService.setDshAuthCookie("dsh-auth-k1=validvalue1", generation));
    ensureLanListening();
    assertTrue(awaitBound(generation, 5000));
    assertTrue(LanProxyService.port(generation) > 0);
    LanAccessPresentation access = lanAccess();
    assertEquals(LanAccessPresentation.State.READY, access.state);
    assertEquals(1, access.services.size());
    assertTrue(LanProxyService.boundLanToken(generation).length() > 0);
    Controller.lifecycle.finishStart(generation);
  }

  @Test
  public void deadBackendReportsUnreachableNotWaiting() throws Exception {
    long generation = Controller.lifecycle.beginStart(false, false);
    Controller.webPort = deadBackendPort();
    assertTrue(LanProxyService.setDshAuthCookie("dsh-auth-k1=validvalue1", generation));
    ensureLanListening();
    assertTrue(awaitBound(generation, 5000));
    int port = LanProxyService.port(generation);
    assertTrue(port > 0);
    String login = lanLogin(generation, port, "secret123");
    assertTrue(login.startsWith("HTTP/1.1 303"));
    String token = sessionCookie(login);
    assertFalse(token.isEmpty());
    String response = lanGet(generation, port, token);
    assertTrue(response.startsWith("HTTP/1.1 502"));
    assertTrue(response.contains("X-Dsha-Lan-Reason: backend-unreachable"));
    Controller.lifecycle.finishStart(generation);
  }

  @Test
  public void protectionDoesNotBlockLanButStopDoes() throws Exception {
    // Política protegida (run ativo): o keepalive continua podendo abrir o listener.
    Controller.demand = true;
    long generation = Controller.lifecycle.beginStart(false, false);
    Controller.webPort = deadBackendPort();
    assertTrue(LanProxyService.setDshAuthCookie("dsh-auth-k1=validvalue1", generation));
    ensureLanListening();
    assertTrue(awaitBound(generation, 5000));
    Controller.lifecycle.finishStart(generation);
    // Stop do usuário: mesmo com cookie válido, o fluxo real não abre listener.
    LanProxyService.stop();
    LanProxyService.clearDshAuth(0);
    long stopped = Controller.lifecycle.beginStop();
    Controller.lifecycle.finishStop(stopped);
    Controller.demand = false;
    assertTrue(LanProxyService.setDshAuthCookie("dsh-auth-k1=validvalue1", generation));
    ensureLanListening();
    assertFalse(LanProxyService.isBound());
    assertEquals(0, LanProxyService.port(generation));
    // Cookie limpo no stop (como o stopWeb faz): apresentação volta a aguardar — sem
    // listener, sem alegar falha.
    LanProxyService.clearDshAuth(generation);
    assertEquals(
        LanAccessPresentation.State.WAITING_AUTH, lanAccess().state);
  }

  @Test
  public void staleListenerDuringNewStartReportsOldBackendFailure() throws Exception {
    // Listener da geração anterior segue aberto enquanto gen1 inicia sem auth: no nível
    // do request vale a credencial antiga (backend morto = 502, falha — não espera);
    // no nível da apresentação, gen1 sem auth = WAITING_AUTH (aguardando backend novo).
    Controller.webPort = deadBackendPort();
    long old = Controller.lifecycle.beginStart(false, false);
    Controller.lifecycle.finishStart(old);
    assertTrue(LanProxyService.setDshAuthCookie("dsh-auth-k0=validvalue0", old));
    ensureLanListening();
    assertTrue(awaitBound(old, 5000));
    int port = LanProxyService.port(old);
    assertTrue(port > 0);
    String login = lanLogin(old, port, "secret123");
    assertTrue(login.startsWith("HTTP/1.1 303"));
    String token = sessionCookie(login);
    assertFalse(token.isEmpty());
    // Novo start admitido ainda sem auth: sem cookie da gen nova, o fluxo real não
    // rebinda nem derruba o listener antigo.
    long generation = Controller.lifecycle.beginStart(false, false);
    assertEquals(old + 1, generation);
    ensureLanListening();
    assertTrue(LanProxyService.isBound());
    assertEquals(port, LanProxyService.port(old));
    assertEquals(0, LanProxyService.port(generation));
    String response = lanGet(old, port, token);
    assertTrue(response.startsWith("HTTP/1.1 502"));
    assertTrue(response.contains("X-Dsha-Lan-Reason: backend-unreachable"));
    assertEquals(
        LanAccessPresentation.State.WAITING_AUTH, lanAccess().state);
    Controller.lifecycle.finishStart(generation);
  }
}
