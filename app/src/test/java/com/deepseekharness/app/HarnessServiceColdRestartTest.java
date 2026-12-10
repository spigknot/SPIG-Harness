package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Service;
import android.content.Context;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.WebHealthProbe;
import com.deepseekharness.app.util.WebLifecycle;
import com.deepseekharness.app.util.WebStartProtection;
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
 * Ciclo 2 (só diagnóstico, sem aparelho, sem mudar produção): processo morto pelo
 * sistema (reason 13 = OTHER, subreason opaco, sem sentinel) + watchdog ON sem
 * recovery. Este teste fixa o contrato atual do restart frio com null intent:
 * sem sessão anterior o serviço aposenta (START_NOT_STICKY); com sessão não
 * resolvida ele protege sem relançar; o watchdog não relança geração 0
 * (probe UNCONFIGURED nunca é candidata) e o orçamento por geração zera por
 * incompatibilidade de geração. Sinais que faltam para distinguir "restart não
 * entregue" de "entregue e bloqueado" estão no parecer (E log), não aqui.
 */
@RunWith(HarnessServiceColdRestartTest.NoApkRunner.class)
@Config(
    sdk = 34,
    manifest = Config.NONE,
    application = HarnessServiceColdRestartTest.App.class,
    shadows = {
      HarnessServiceColdRestartTest.Controller.class,
      HarnessServiceColdRestartTest.Bridge.class,
      HarnessServiceColdRestartTest.Log.class
    })
@LooperMode(LooperMode.Mode.PAUSED)
public final class HarnessServiceColdRestartTest {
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
    static int webPort = 9;
    static int restartAttempts;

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
      restartAttempts++;
      return false;
    }
  }

  private App app;
  private org.robolectric.android.controller.ServiceController<HarnessService> service;

  private ConfigStore config() {
    return new ConfigStore(app);
  }

  @Before
  public void prepare() throws Exception {
    app = (App) RuntimeEnvironment.getApplication();
    app.getApplicationInfo().nativeLibraryDir = app.getFilesDir().getAbsolutePath();
    Log.entries.clear();
    Controller.value = Shadow.newInstanceOf(HarnessController.class);
    Controller.lifecycle = new WebLifecycle();
    Controller.protection =
        new WebStartProtection(Controller.lifecycle, android.os.SystemClock::elapsedRealtime);
    Controller.demand = false;
    Controller.unresolved = false;
    Controller.webPort = 9;
    Controller.restartAttempts = 0;
    config().setWelcomed(true);
    config().setBackgroundWatchdogEnabled(true);
    config().setBackgroundBootArmed(false);
    service = Robolectric.buildService(HarnessService.class).create();
  }

  @After
  public void close() {
    Controller.protection.cancelAll();
    if (service != null) service.destroy();
    ShadowLooper.shadowMainLooper().idle();
    Log.entries.clear();
  }

  @Test
  public void nullRestartWithoutPriorStateRetiresWithoutRelaunch() {
    // Morte sem sessão anterior: aposenta (START_NOT_STICKY), sem relançar, sem
    // tocar o ledger do watchdog — mesmo com watchdog ON.
    int result = service.get().onStartCommand(null, 0, 1);
    assertEquals(Service.START_NOT_STICKY, result);
    assertEquals(0, Controller.restartAttempts);
    assertEquals(0, config().getBackgroundWatchdogAttempts());
    assertEquals(0L, config().getBackgroundWatchdogLastRestart());
    assertTrue(
        Log.entries.stream().anyMatch(line -> line.startsWith("SERVICE_RETIRE_IDLE ")));
  }

  @Test
  public void nullRestartWithUnresolvedSessionProtectsWithoutRelaunch() {
    // Pós-restore com sessão não resolvida: mantém vivo (keepalive), mas NÃO
    // relança o Web; o watchdog também não relança (probe UNCONFIGURED nunca é
    // candidata). É o estado "verificando sessão anterior" do ciclo 2.
    Controller.unresolved = true;
    int result = service.get().onStartCommand(null, 0, 1);
    assertEquals(Service.START_STICKY, result);
    assertEquals(0, Controller.restartAttempts);
    assertEquals(0, config().getBackgroundWatchdogAttempts());
    assertFalse(Log.entries.stream().anyMatch(line -> line.startsWith("SERVICE_RETIRE_IDLE ")));
    assertTrue(WebHealthProbe.probe("", Controller.webPort, () -> true, 3000).state
        == WebHealthProbe.State.UNCONFIGURED);
    assertFalse(
        WebHealthProbe.probe("", Controller.webPort, () -> true, 3000).restartCandidate());
  }

  @Test
  public void watchdogBudgetResetsAcrossDeathWhileLedgerPersists() {
    // Ledger pré-morte (3 tentativas na gen 7) persiste intacto, mas a geração
    // nova (0) zera o orçamento efetivo por incompatibilidade de geração.
    config().recordBackgroundWatchdogRestart(1_000L, 7);
    config().recordBackgroundWatchdogRestart(2_000L, 7);
    config().recordBackgroundWatchdogRestart(3_000L, 7);
    assertEquals(3, config().getBackgroundWatchdogAttempts());
    int result = service.get().onStartCommand(null, 0, 1);
    assertEquals(Service.START_NOT_STICKY, result);
    assertEquals(3, config().getBackgroundWatchdogAttempts());
    assertEquals(7L, config().getBackgroundWatchdogGeneration());
    assertEquals(
        0,
        com.deepseekharness.app.util.BackgroundWatchdogPolicy.effectiveAttempts(
            config().getBackgroundWatchdogAttempts(),
            config().getBackgroundWatchdogGeneration(),
            Controller.lifecycle.generation()));
  }
}
