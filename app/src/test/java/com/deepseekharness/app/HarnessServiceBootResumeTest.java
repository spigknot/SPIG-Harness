package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.core.WebStopCoordinator;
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
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowService;

/**
 * Boot sem Activity: worker espera a gate transitória (restore) e inicia; opt-out/stop
 * manual nunca ressuscita; orçamento compartilhado limita retries; geração concorrente
 * vence; keepalive re-dirige com backoff e aposenta quando não há nada pendente.
 */
@RunWith(HarnessServiceBootResumeTest.NoApkRunner.class)
@Config(
    sdk = 34,
    manifest = Config.NONE,
    application = HarnessServiceBootResumeTest.App.class,
    shadows = {
      HarnessServiceBootResumeTest.Controller.class,
      HarnessServiceBootResumeTest.Bridge.class,
      HarnessServiceBootResumeTest.Log.class
    })
@LooperMode(LooperMode.Mode.PAUSED)
public final class HarnessServiceBootResumeTest {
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

  @Implements(value = DiagnosticLog.class, isInAndroidSdk = false)
  public static final class Log {
    static final java.util.List<String> entries = new java.util.concurrent.CopyOnWriteArrayList<>();
    static volatile java.util.concurrent.CountDownLatch bootStarted;

    @Implementation
    protected static void record(Context context, String stage, String message) {
      entries.add(stage + " " + message);
      if ("BACKGROUND_BOOT_START".equals(stage)) bootStarted.countDown();
    }
  }

  @Implements(value = HarnessController.class, isInAndroidSdk = false)
  public static final class Controller {
    static HarnessController value;
    static WebLifecycle lifecycle;
    static WebStartProtection protection;
    static boolean demand;
    static boolean unresolved;
    static volatile boolean restoring;
    static boolean canAuto = true;
    static boolean environmentReady = true;
    static String authUrl = "";
    static int restarts;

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
      return restoring;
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
      return canAuto;
    }

    @Implementation
    protected boolean isEnvironmentReady() {
      return environmentReady;
    }

    @Implementation
    protected long getWebGeneration() {
      return lifecycle.generation();
    }

    @Implementation
    protected String getWebAuthUrl() {
      return authUrl;
    }

    @Implementation
    protected ConfigStore config() {
      return new ConfigStore(RuntimeEnvironment.getApplication());
    }

    @Implementation
    protected WebStopCoordinator.Result lastStopResult() {
      return new WebStopCoordinator.Result(WebStopCoordinator.Status.STOPPED, "fixture", "");
    }

    @Implementation
    protected String lastStopError() {
      return "";
    }

    static boolean captureRestore;
    static Runnable restoreCallback;

    @Implementation
    protected void restoreRunningWebSession(Runnable completed) {
      restoring = true;
      if (captureRestore && completed != null) {
        restoreCallback = completed;
        return;
      }
      restoring = false;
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
      restarts++;
      return true;
    }
  }

  private App app;
  private org.robolectric.android.controller.ServiceController<HarnessService> service;

  private ConfigStore config() {
    return new ConfigStore(app);
  }

  @Before
  public void prepare() {
    app = (App) RuntimeEnvironment.getApplication();
    Log.bootStarted = new java.util.concurrent.CountDownLatch(1);
    Log.entries.clear();
    Controller.value = Shadow.newInstanceOf(HarnessController.class);
    Controller.lifecycle = new WebLifecycle();
    Controller.protection =
        new WebStartProtection(Controller.lifecycle, android.os.SystemClock::elapsedRealtime);
    Controller.demand = false;
    Controller.unresolved = false;
    Controller.restoring = false;
    Controller.canAuto = true;
    Controller.environmentReady = true;
    Controller.authUrl = "";
    Controller.restarts = 0;
    Controller.captureRestore = false;
    Controller.restoreCallback = null;
    ConfigStore store = config();
    store.setBackgroundStartOnBoot(false);
    store.setBackgroundBootArmed(false);
    store.setBackgroundWatchdogEnabled(false);
    store.clearBackgroundWatchdog();
    service = Robolectric.buildService(HarnessService.class).create();
  }

  @After
  public void close() {
    Controller.protection.cancelAll();
    Controller.restoring = false;
    if (service != null) service.destroy();
    ShadowLooper.shadowMainLooper().idle();
  }

  private int countBootStarts() {
    int count = 0;
    for (String entry : Log.entries)
      if (entry.contains("BACKGROUND_BOOT_START")) count++;
    return count;
  }

  private boolean serviceStopped() {
    return Shadow.<ShadowService>extract(service.get()).isStoppedBySelf();
  }

  private void armBoot() {
    ConfigStore store = config();
    store.setBackgroundStartOnBoot(true);
    store.setWelcomed(true);
    store.setBackgroundBootArmed(true);
  }

  @Test
  public void workerWaitsForRestoreThenStartsWithoutActivity() throws Exception {
    armBoot();
    Controller.restoring = true;
    Thread worker =
        new Thread(
            () -> service.get().runBootAttempt(), "fixture-boot-attempt");
    worker.start();
    Thread.sleep(2500);
    Controller.restoring = false;
    worker.join(15_000);
    assertFalse(worker.isAlive());
    assertEquals(1, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(1, countBootStarts());
    assertFalse(serviceStopped());
  }

  @Test
  public void optOutAndManualStopNeverResurrect() {
    armBoot();
    config().setBackgroundStartOnBoot(false);
    service.get().runBootAttempt();
    assertEquals(0, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(0, countBootStarts());
    armBoot();
    long stopped = Controller.lifecycle.beginStop();
    Controller.lifecycle.finishStop(stopped);
    service.get().runBootAttempt();
    assertEquals(0, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(0, countBootStarts());
  }

  @Test
  public void exhaustedBudgetClearsArmWithoutStarting() {
    armBoot();
    for (int i = 0; i < 5; i++) config().recordBackgroundWatchdogRestart(1000L * (i + 1), 0);
    service.get().runBootAttempt();
    assertEquals(0, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(0, countBootStarts());
  }

  @Test
  public void concurrentGenerationClearsArmWithoutDoubleStart() {
    armBoot();
    long generation = Controller.lifecycle.beginStart(false, false);
    service.get().runBootAttempt();
    assertEquals(0, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    Controller.lifecycle.finishStart(generation);
  }

  @Test
  public void keepaliveRedrivesWhileBudgetLastsThenBacksOff() {
    armBoot();
    service.get().keepaliveIdle();
    assertEquals(1, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(1, countBootStarts());
    config().setBackgroundBootArmed(true);
    service.get().keepaliveIdle();
    assertEquals(1, Controller.restarts);
    assertTrue(config().isBackgroundBootArmed());
    assertFalse(serviceStopped());
  }

  @Test
  public void keepaliveIdleRetiresWhenNothingPending() {
    service.get().keepaliveIdle();
    ShadowLooper.idleMainLooper();
    assertTrue(serviceStopped());
  }

  @Test
  public void keepaliveIdleKeepsArmButRetiresWhenEnvNotReady() {
    armBoot();
    Controller.environmentReady = false;
    service.get().keepaliveIdle();
    ShadowLooper.idleMainLooper();
    assertEquals(0, Controller.restarts);
    assertTrue(config().isBackgroundBootArmed());
    assertTrue(serviceStopped());
    assertTrace("BOOT_ARM KEEP env generation=0");
  }

  private java.util.List<String> bootArmLines() {
    java.util.List<String> lines = new java.util.ArrayList<>();
    for (String entry : Log.entries)
      if (entry.contains("BOOT_ARM")) lines.add(entry);
    return lines;
  }

  private void assertTrace(String prefix) {
    assertEquals(1, bootArmLines().size());
    assertTrue(
        "trace inesperado: " + bootArmLines(), bootArmLines().get(0).startsWith(prefix));
  }

  @Test
  public void traceNamesOptOutGate() {
    armBoot();
    config().setBackgroundStartOnBoot(false);
    service.get().runBootAttempt();
    assertTrace("BOOT_ARM CLEAR opt_out generation=0");
  }

  @Test
  public void traceNamesBudgetExhaustedGate() {
    armBoot();
    for (int i = 0; i < 5; i++) config().recordBackgroundWatchdogRestart(1000L * (i + 1), 0);
    service.get().runBootAttempt();
    assertTrace("BOOT_ARM CLEAR exhausted generation=0");
  }

  @Test
  public void traceNamesBackoffWaitGate() {
    armBoot();
    long now = android.os.SystemClock.elapsedRealtime();
    config().recordBackgroundWatchdogRestart(now, 0);
    service.get().keepaliveIdle();
    assertTrace("BOOT_ARM KEEP wait generation=0");
    assertFalse(serviceStopped());
  }

  @Test
  public void traceNamesReadyAttempt() {
    armBoot();
    service.get().runBootAttempt();
    assertTrace("BOOT_ARM START ready generation=0");
    assertEquals(1, countBootStarts());
  }

  @Test
  public void traceDedupesRepeatedTicksAndLogsTransitions() {
    armBoot();
    long now = android.os.SystemClock.elapsedRealtime();
    config().recordBackgroundWatchdogRestart(now, 0);
    service.get().keepaliveIdle();
    service.get().keepaliveIdle();
    service.get().keepaliveIdle();
    assertEquals(1, bootArmLines().size());
    assertTrue(bootArmLines().get(0).startsWith("BOOT_ARM KEEP wait generation=0"));
    Controller.environmentReady = false;
    service.get().keepaliveIdle();
    assertEquals(2, bootArmLines().size());
    assertTrue(bootArmLines().get(1).startsWith("BOOT_ARM KEEP env generation=0"));
  }

  @Test
  public void traceNamesRestoreWaitThenReady() throws Exception {
    armBoot();
    Controller.restoring = true;
    Thread worker =
        new Thread(() -> service.get().runBootAttempt(), "fixture-boot-trace");
    worker.start();
    Thread.sleep(2500);
    Controller.restoring = false;
    worker.join(15_000);
    assertFalse(worker.isAlive());
    assertEquals(2, bootArmLines().size());
    assertTrue(bootArmLines().get(0).startsWith("BOOT_ARM KEEP restore generation=0"));
    assertTrue(bootArmLines().get(1).startsWith("BOOT_ARM START ready generation=0"));
  }

  /**
   * f31005ed: restore conclui sem nada enquanto o worker espera. Antes do fix, o callback
   * de conclusão aposentava o serviço (sem tick, sem proteção) e o worker órfão saía sem
   * tentar: ARM parado para sempre, sem node, sem wake. Com o fix, o callback com ARM
   * pendente adia o retire para o worker decidir — que inicia de verdade, sem Activity.
   */
  @Test
  public void restoreCompletionDefersRetireWhileBootAttemptOutstanding() throws Exception {
    Controller.captureRestore = true;
    service.destroy();
    service = Robolectric.buildService(HarnessService.class).create();
    armBoot();
    service.get().onStartCommand(
        new Intent(app, HarnessService.class).setAction(HarnessService.ACTION_BOOT), 0, 1);
    // Sincroniza pela thread do worker (dentro do wait => viu restoring=true): replica o
    // restore rápido do f31005ed, sem timeout de 60s.
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    Thread bootWorker = null;
    while (android.os.SystemClock.elapsedRealtime() < deadline && bootWorker == null) {
      Thread.sleep(100);
      for (Thread t : Thread.getAllStackTraces().keySet()) {
        if (t.getName().equals("dsha-boot-start") && t.getState() == Thread.State.TIMED_WAITING) {
          bootWorker = t;
        }
      }
    }
    assertNotNull("worker deve estar esperando o restore", bootWorker);
    // io conclui sem nada vivo: o callback adia o retire (ARM pendente + worker em voo);
    // o worker acorda, vê gate verde e inicia — uma única partida real, sem Activity.
    Controller.restoring = false;
    assertNotNull(Controller.restoreCallback);
    Controller.restoreCallback.run();
    long joinDeadline = android.os.SystemClock.elapsedRealtime() + 15_000;
    while (android.os.SystemClock.elapsedRealtime() < joinDeadline
        && !Thread.getAllStackTraces().keySet().stream()
            .filter(t -> t.getName().equals("dsha-boot-start"))
            .allMatch(t -> t.getState() == Thread.State.TERMINATED)) {
      Thread.sleep(100);
    }
    assertEquals(1, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(1, countBootStarts());
    assertFalse(serviceStopped());
    assertEquals(
        1,
        bootArmLines().stream().filter(l -> l.startsWith("BOOT_ARM KEEP restore")).count());
    assertEquals(
        0,
        Log.entries.stream().filter(l -> l.startsWith("SERVICE_RETIRE_IDLE")).count());
  }

  @Test
  public void restoreCompletionBeforeWorkerStartStillBoots() throws Exception {
    Controller.captureRestore = true;
    service.destroy();
    service = Robolectric.buildService(HarnessService.class).create();
    armBoot();
    // Ordem inversa: restore conclui antes do worker nascer (sem espera, sem ARM morto).
    Controller.restoring = false;
    assertNotNull(Controller.restoreCallback);
    Controller.restoreCallback.run();
    service.get().onStartCommand(
        new Intent(app, HarnessService.class).setAction(HarnessService.ACTION_BOOT), 0, 1);
    assertTrue("boot marker not published", Log.bootStarted.await(15, java.util.concurrent.TimeUnit.SECONDS));
    assertEquals(1, Controller.restarts);
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(1, countBootStarts());
    assertFalse(serviceStopped());
  }

  @Test
  public void restoreCompletionRetiresNormallyOnOptOut() throws Exception {
    Controller.captureRestore = true;
    service.destroy();
    service = Robolectric.buildService(HarnessService.class).create();
    armBoot();
    config().setBackgroundStartOnBoot(false);
    Controller.restoring = false;
    assertNotNull(Controller.restoreCallback);
    Controller.restoreCallback.run();
    ShadowLooper.idleMainLooper();
    assertEquals(0, Controller.restarts);
    assertTrue(config().isBackgroundBootArmed());
    assertTrue(serviceStopped());
  }

  @Test
  public void restoreCompletionDefersRetireOnUserStopUntilKeepalive() throws Exception {
    Controller.captureRestore = true;
    service.destroy();
    service = Robolectric.buildService(HarnessService.class).create();
    armBoot();
    long stopped = Controller.lifecycle.beginStop();
    Controller.lifecycle.finishStop(stopped);
    Controller.restoring = false;
    assertNotNull(Controller.restoreCallback);
    Controller.restoreCallback.run();
    ShadowLooper.idleMainLooper();
    // Stop manual não ressuscita, mas o retire vem pelo keepalive (CLEAR), não aqui:
    // serviço segue vivo até o próximo tick, sem nenhum start.
    assertEquals(0, Controller.restarts);
    assertFalse(serviceStopped());
    service.get().keepaliveIdle();
    ShadowLooper.idleMainLooper();
    assertTrue(serviceStopped());
    assertFalse(config().isBackgroundBootArmed());
    assertEquals(0, countBootStarts());
  }

  @Test
  public void restoreCompletionDefersRetireWhenEnvNotReady() throws Exception {
    Controller.captureRestore = true;
    service.destroy();
    service = Robolectric.buildService(HarnessService.class).create();
    armBoot();
    Controller.environmentReady = false;
    Controller.restoring = false;
    assertNotNull(Controller.restoreCallback);
    Controller.restoreCallback.run();
    ShadowLooper.idleMainLooper();
    // Ambiente não pronto precisa do usuário: callback adia, keepalive aposenta, ARM fica.
    assertFalse(serviceStopped());
    service.get().keepaliveIdle();
    ShadowLooper.idleMainLooper();
    assertTrue(serviceStopped());
    assertTrue(config().isBackgroundBootArmed());
    assertEquals(0, Controller.restarts);
  }
}
