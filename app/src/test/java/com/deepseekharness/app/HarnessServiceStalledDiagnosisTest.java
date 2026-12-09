package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.core.WebStopCoordinator;
import com.deepseekharness.app.util.WebLifecycle;
import com.deepseekharness.app.util.WebStartProtection;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
import org.robolectric.shadows.ShadowService;

/**
 * Serviço real, controller dublado: remanescente de start falho marca UMA vez por geração,
 * sem aposentar; preparação, nova geração, auth válida, sessão viva, restore ambíguo e stop
 * confirmado não são tocados. Falha no 1292caeb (marcava e tentava aposentar a cada tick).
 */
@RunWith(HarnessServiceStalledDiagnosisTest.NoApkRunner.class)
@Config(
    sdk = 34,
    manifest = Config.NONE,
    application = HarnessServiceStalledDiagnosisTest.App.class,
    shadows = {
      HarnessServiceStalledDiagnosisTest.Controller.class,
      HarnessServiceStalledDiagnosisTest.Bridge.class
    })
@LooperMode(LooperMode.Mode.PAUSED)
public final class HarnessServiceStalledDiagnosisTest {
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

  @Implements(value = HarnessController.class, isInAndroidSdk = false)
  public static final class Controller {
    static HarnessController value;
    static WebLifecycle lifecycle;
    static WebStartProtection protection;
    static boolean demand;
    static boolean unresolved;
    static boolean restoring;
    static boolean canAuto;
    static String authUrl = "";
    static int webPort = 9;
    static int restarts;
    static int reports;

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
    protected long getWebGeneration() {
      return lifecycle.generation();
    }

    @Implementation
    protected String getWebAuthUrl() {
      return authUrl;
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
    protected WebStopCoordinator.Result lastStopResult() {
      return new WebStopCoordinator.Result(WebStopCoordinator.Status.STOPPED, "fixture", "");
    }

    @Implementation
    protected String lastStopError() {
      return "";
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
    protected void reportWebHealth(long generation, boolean healthy) {
      reports++;
    }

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

  @Before
  public void prepare() {
    app = (App) RuntimeEnvironment.getApplication();
    Controller.value = Shadow.newInstanceOf(HarnessController.class);
    Controller.lifecycle = new WebLifecycle();
    Controller.protection =
        new WebStartProtection(Controller.lifecycle, android.os.SystemClock::elapsedRealtime);
    Controller.demand = false;
    Controller.unresolved = false;
    Controller.restoring = false;
    Controller.canAuto = false;
    Controller.authUrl = "";
    Controller.webPort = 9;
    Controller.restarts = 0;
    Controller.reports = 0;
    service = Robolectric.buildService(HarnessService.class).create();
  }

  @After
  public void close() {
    Controller.protection.cancelAll();
    if (service != null) service.destroy();
    org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
  }

  /** Linhas BACKGROUND_START_STALLED no arquivo bruto (sem compactação de display). */
  private int countStalledMarks() throws Exception {
    com.deepseekharness.app.backup.AndroidBackupFileSystem fs =
        new com.deepseekharness.app.backup.AndroidBackupFileSystem();
    File folder =
        com.deepseekharness.app.util.ColdInstallPackages.privateFiles(
            fs, new File(app.getApplicationInfo().dataDir), app.getFilesDir());
    File history = new File(folder, "diagnostic-events.txt");
    if (!history.isFile()) return 0;
    String raw = new String(Files.readAllBytes(history.toPath()), StandardCharsets.UTF_8);
    return raw.split("BACKGROUND_START_STALLED", -1).length - 1;
  }

  private boolean serviceStopped() {
    return Shadow.<ShadowService>extract(service.get()).isStoppedBySelf();
  }

  /** Geração 1 iniciada e concluída sem auth: o remanescente canônico. */
  private void arrangeFailedStartRemnant() {
    long generation = Controller.lifecycle.beginStart(false, false);
    assertTrue(Controller.lifecycle.finishStart(generation));
    Controller.demand = true;
    Controller.authUrl = "";
  }

  @Test
  public void stalledRemnantMarksExactlyOnceAcrossTicks() throws Exception {
    arrangeFailedStartRemnant();
    int before = countStalledMarks();
    for (int i = 0; i < 5; i++) assertTrue(service.get().noteStalledStartIfRemnant());
    assertEquals(before + 1, countStalledMarks());
    assertFalse(serviceStopped());
    assertEquals(0, Controller.restarts);
  }

  @Test
  public void preparationAndNewGenerationAreUntouched() throws Exception {
    int before = countStalledMarks();
    assertNotNull(Controller.protection.begin());
    assertFalse(service.get().noteStalledStartIfRemnant());
    Controller.protection.cancelAll();
    long generation = Controller.lifecycle.beginStart(false, false);
    assertTrue(generation > 0);
    assertFalse(service.get().noteStalledStartIfRemnant());
    Controller.lifecycle.finishStart(generation);
    assertEquals(before, countStalledMarks());
    assertFalse(serviceStopped());
  }

  @Test
  public void liveAuthAndSessionAreUntouched() throws Exception {
    arrangeFailedStartRemnant();
    Controller.authUrl = "http://127.0.0.1:9/?token=" + "a".repeat(43);
    int before = countStalledMarks();
    for (int i = 0; i < 5; i++) assertFalse(service.get().noteStalledStartIfRemnant());
    assertEquals(before, countStalledMarks());
    assertFalse(serviceStopped());
  }

  @Test
  public void ambiguousRestoreStatesAreUntouched() throws Exception {
    arrangeFailedStartRemnant();
    Controller.restoring = true;
    assertFalse(service.get().noteStalledStartIfRemnant());
    Controller.restoring = false;
    Controller.unresolved = true;
    assertFalse(service.get().noteStalledStartIfRemnant());
    Controller.unresolved = false;
    assertEquals(0, countStalledMarks());
    assertFalse(serviceStopped());
  }

  @Test
  public void confirmedStopLeavesNoMark() throws Exception {
    arrangeFailedStartRemnant();
    long stopped = Controller.lifecycle.beginStop();
    Controller.lifecycle.finishStop(stopped);
    Controller.demand = false;
    int before = countStalledMarks();
    assertFalse(service.get().noteStalledStartIfRemnant());
    assertEquals(before, countStalledMarks());
  }
}
