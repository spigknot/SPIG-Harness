package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.WebLifecycle;
import com.deepseekharness.app.util.WebStartProtection;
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
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowLooper;

/**
 * Diagnóstico debug-only do cold restart (sem relançar, sem mudar gates): emite
 * enums/inteiros no logcat para entrega do onStartCommand (NULL/BOOT/OTHER) e
 * desfecho do restore (KEEP/ARMED/RETIRE). Sem action arbitrária, paths,
 * heartbeat persistente ou credencial. Ausência da linha NÃO prova ausência de
 * entrega (buffer do logcat pode girar); presença prova entrega+desfecho.
 */
@RunWith(HarnessServiceColdRestartDiagnosticsTest.NoApkRunner.class)
@Config(
    sdk = 34,
    manifest = Config.NONE,
    application = HarnessServiceColdRestartDiagnosticsTest.App.class,
    shadows = {
      HarnessServiceColdRestartDiagnosticsTest.Controller.class,
      HarnessServiceColdRestartDiagnosticsTest.Bridge.class,
      HarnessServiceColdRestartDiagnosticsTest.Log.class
    })
@LooperMode(LooperMode.Mode.PAUSED)
public final class HarnessServiceColdRestartDiagnosticsTest {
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
    static boolean demand;
    static boolean unresolved;
    static Runnable pendingRestore;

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
      return 9;
    }

    @Implementation
    protected ConfigStore config() {
      return new ConfigStore(RuntimeEnvironment.getApplication());
    }

    @Implementation
    protected com.deepseekharness.app.core.WebStopCoordinator.Result lastStopResult() {
      return null;
    }

    @Implementation
    protected String lastStopError() {
      return "";
    }

    @Implementation
    protected void restoreRunningWebSession(Runnable completed) {
      pendingRestore = completed;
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

  private static List<String> coldRestartLines() {
    java.util.ArrayList<String> out = new java.util.ArrayList<>();
    for (ShadowLog.LogItem item : ShadowLog.getLogsForTag("DSHA")) {
      if (item.msg != null && item.msg.startsWith("COLD_RESTART")) out.add(item.msg);
    }
    return out;
  }

  private void runPendingRestore() {
    assertTrue(Controller.pendingRestore != null);
    Controller.pendingRestore.run();
    Controller.pendingRestore = null;
    ShadowLooper.shadowMainLooper().idle();
  }

  @Before
  public void prepare() throws Exception {
    app = (App) RuntimeEnvironment.getApplication();
    app.getApplicationInfo().nativeLibraryDir = app.getFilesDir().getAbsolutePath();
    Log.entries.clear();
    ShadowLog.clear();
    Controller.value = Shadow.newInstanceOf(HarnessController.class);
    Controller.lifecycle = new WebLifecycle();
    Controller.protection =
        new WebStartProtection(Controller.lifecycle, android.os.SystemClock::elapsedRealtime);
    Controller.demand = false;
    Controller.unresolved = false;
    Controller.pendingRestore = null;
    new ConfigStore(app).setWelcomed(true);
  }

  @After
  public void close() {
    Controller.protection.cancelAll();
    if (service != null) service.destroy();
    ShadowLooper.shadowMainLooper().idle();
    Log.entries.clear();
    ShadowLog.clear();
  }

  @Test
  public void nullIntentDeliveryIsLoggedWithoutAction() {
    service = Robolectric.buildService(HarnessService.class).create();
    service.get().onStartCommand(null, 0, 7);
    List<String> lines = coldRestartLines();
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).startsWith("COLD_RESTART_DELIVERY kind=NULL"));
    assertTrue(lines.get(0).contains("startId=7"));
  }

  @Test
  public void bootIntentDeliveryIsLogged() {
    service = Robolectric.buildService(HarnessService.class).create();
    service
        .get()
        .onStartCommand(
            new Intent(app, HarnessService.class).setAction(HarnessService.ACTION_BOOT), 0, 3);
    List<String> lines = coldRestartLines();
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).startsWith("COLD_RESTART_DELIVERY kind=BOOT"));
    assertTrue(lines.get(0).contains("startId=3"));
  }

  @Test
  public void otherIntentDeliveryOmitsArbitraryAction() {
    service = Robolectric.buildService(HarnessService.class).create();
    String action = HarnessService.ACTION_START;
    service.get().onStartCommand(new Intent(app, HarnessService.class).setAction(action), 0, 5);
    List<String> lines = coldRestartLines();
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).startsWith("COLD_RESTART_DELIVERY kind=OTHER"));
    assertFalse(lines.get(0).contains(action));
  }

  @Test
  public void restoreResolveRetireIsLogged() {
    service = Robolectric.buildService(HarnessService.class).create();
    runPendingRestore();
    List<String> lines = coldRestartLines();
    assertEquals("lines=" + lines, 1, lines.size());
    assertTrue("lines=" + lines, lines.get(0).startsWith("COLD_RESTART_RESOLVE outcome=RETIRE"));
    assertTrue("lines=" + lines, lines.get(0).contains("gen=0"));
  }

  @Test
  public void restoreResolveKeepIsLogged() {
    Controller.demand = true;
    service = Robolectric.buildService(HarnessService.class).create();
    runPendingRestore();
    List<String> lines = coldRestartLines();
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).startsWith("COLD_RESTART_RESOLVE outcome=KEEP"));
  }

  @Test
  public void restoreResolveArmedIsLoggedWithoutStarting() {
    new ConfigStore(app).setBackgroundStartOnBoot(true);
    new ConfigStore(app).setBackgroundBootArmed(true);
    service = Robolectric.buildService(HarnessService.class).create();
    runPendingRestore();
    List<String> lines = coldRestartLines();
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).startsWith("COLD_RESTART_RESOLVE outcome=ARMED"));
  }

  @Test
  public void diagnosticLinesCarryOnlyEnumsAndIntegers() {
    Controller.demand = true;
    service = Robolectric.buildService(HarnessService.class).create();
    service.get().onStartCommand(null, 0, 1);
    runPendingRestore();
    for (String line : coldRestartLines()) {
      assertFalse("line=" + line, line.contains("token"));
      assertFalse("line=" + line, line.contains("http"));
      assertFalse("line=" + line, line.contains("Cookie"));
      assertFalse("line=" + line, line.contains("/root"));
      assertFalse("line=" + line, line.contains("ACTION_"));
      assertTrue(
          "line=" + line, line.matches("COLD_RESTART_[A-Z]+ [a-zA-Z]+=\\S+( [a-zA-Z]+=\\S+)*"));
    }
    assertFalse("lines=" + coldRestartLines(), coldRestartLines().isEmpty());
  }
}
