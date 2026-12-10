package com.deepseekharness.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import com.deepseekharness.app.DshaApp;
import com.deepseekharness.app.backup.RuntimeDescriptor;
import com.deepseekharness.app.runtime.ProotBootstrap;
import com.deepseekharness.app.util.UiText;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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

/**
 * Integração sem aparelho: start admitido morre no estágio runtime-tools (sem .so nativo no
 * ambiente host, como num cold boot sem runtime extraído) — nenhum node é lançado, a falha é
 * registrada com o stage exato e a gate de recovery fecha (sem retry). Vale para a admissão
 * automática do BOOT e para a manual: passado o gate, o pipeline é o mesmo.
 */
@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = 34,
    application = WebLifecycleToolsStageFailureTest.App.class,
    shadows = {
      WebLifecycleToolsStageFailureTest.HostMetadata.class,
      WebLifecycleToolsStageFailureTest.GrantedStorage.class
    })
public final class WebLifecycleToolsStageFailureTest {
  @Implements(android.os.Environment.class)
  public static final class GrantedStorage extends org.robolectric.shadows.ShadowEnvironment {
    @Implementation
    protected static boolean isExternalStorageManager() {
      return true;
    }
  }

  /** Apenas lstat de metadados para diretórios host vazios; sem I/O guest/transação. */
  @Implements(Os.class)
  public static final class HostMetadata {
    @Implementation
    protected static StructStat lstat(String path) throws ErrnoException {
      Path candidate = Path.of(path);
      if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS))
        throw new ErrnoException("lstat", OsConstants.ENOENT);
      int mode =
          Files.isSymbolicLink(candidate)
              ? 0120000
              : Files.isDirectory(candidate) ? 0040000 : 0100000;
      return new StructStat(1, path.hashCode(), mode | 0700, 1, 0, 0, 0, 0, 0, 0, 0, 4096, 0);
    }
  }

  public static final class App extends DshaApp {
    @Override
    public void onCreate() {}
  }

  /** Fake mínimo: ambiente pronto, mas qualquer lançamento guest é proibido e contado. */
  static final class FailingToolsBoot extends ProotBootstrap {
    volatile boolean ready;
    final AtomicInteger execLaunches = new AtomicInteger();
    final RuntimeDescriptor descriptor;

    FailingToolsBoot(Context context) throws Exception {
      super(context);
      var fields = new LinkedHashMap<String, Object>();
      fields.put("version", 1L);
      fields.put("baseVersion", "10");
      fields.put("dshVersion", "0.2.1-rc.2");
      fields.put("launcherContract", "TEST");
      fields.put("launcherInputs", Map.of());
      fields.put("bridgeProtocol", 1L);
      fields.put("inputs", Map.of());
      fields.put("dataRead", List.of("v1"));
      fields.put("dataWrite", "v1");
      fields.put("runtimeId", RuntimeDescriptor.calculateId(fields));
      descriptor = new RuntimeDescriptor(fields);
    }

    @Override
    public boolean isEnvironmentReady() {
      return ready;
    }

    @Override
    public RuntimeDescriptor expectedRuntimeDescriptor() {
      return descriptor;
    }

    @Override
    public RuntimeDescriptor installedRuntimeDescriptor() {
      return descriptor;
    }

    @Override
    public Process execRootfs(String command) throws IOException {
      execLaunches.incrementAndGet();
      throw new IOException("MUST_NOT_LAUNCH");
    }

    @Override
    public Process execRootfs(String command, Map<String, String> environment)
        throws IOException {
      execLaunches.incrementAndGet();
      throw new IOException("MUST_NOT_LAUNCH");
    }
  }

  App app;
  FailingToolsBoot boot;
  WebLifecycleResponsivenessTest.Screens screens;
  HarnessController controller;
  WebLifecycleController lifecycle;
  HarnessSessionState state;
  WebLifecycleResponsivenessTest.Pending pending;

  @Before
  public void create() throws Exception {
    app = (App) RuntimeEnvironment.getApplication();
    app.getApplicationInfo().nativeLibraryDir = app.getFilesDir().getAbsolutePath();
    UiText.setLanguage("zh");
    // DshaApp real instala o provider no onCreate; o App de teste é mínimo, então instala
    // um stub aqui (só snapshot; sem rede/guest).
    com.deepseekharness.app.runtime.RuntimeHostPorts.fromOwner(app)
        .install(
            new com.deepseekharness.app.runtime.RuntimeHostPorts.Provider() {
              @Override
              public com.deepseekharness.app.runtime.RuntimeHostPorts.Settings snapshot() {
                return new com.deepseekharness.app.runtime.RuntimeHostPorts.Settings(
                    "auto", false, true, false);
              }

              @Override
              public void stage(String value) {}

              @Override
              public void record(String kind, String detail) {}

              @Override
              public void failure(Throwable error) {}
            });
    state = app.harnessSession();
    state.io.shutdownNow();
    pending = new WebLifecycleResponsivenessTest.Pending();
    var field = HarnessSessionState.class.getDeclaredField("io");
    field.setAccessible(true);
    field.set(state, pending);
    screens = new WebLifecycleResponsivenessTest.Screens();
    boot = new FailingToolsBoot(app);
    controller = new HarnessController(app, boot);
    var web = HarnessController.class.getDeclaredField("web");
    web.setAccessible(true);
    lifecycle = new WebLifecycleController(controller, state, screens);
    web.set(controller, lifecycle);
  }

  @After
  public void close() {
    if (pending != null) pending.shutdownNow();
  }

  private void runQueuedWorker() throws InterruptedException {
    assertEquals(1, pending.queued.size());
    Thread worker = new Thread(pending.queued.remove(0), "fixture-start-worker");
    worker.start();
    worker.join(10_000);
    assertTrue(!worker.isAlive());
  }

  @Test
  public void bootAutomaticStartStopsAtToolsStageWithoutLaunching() throws Exception {
    boot.ready = true;
    assertTrue("admissão automática deve passar", controller.canAutoRestart());
    List<String> status = new ArrayList<>();
    // Diagnóstico de flake (agregado): status carrega o MOTIVO da rejeição
    // (só texto de UI, sem credencial) para a próxima falha se auto-identificar.
    assertTrue("admissão automática deve passar; status=" + status,
        controller.restartWebAutomatically(0, status::add));
    runQueuedWorker();
    assertEquals("nenhum node pode ser lançado", 0, boot.execLaunches.get());
    assertEquals(1, controller.getWebGeneration());
    assertTrue(pending.queued.isEmpty());
    assertEquals(
        UiText.text("检查随包运行工具"), controller.startupDiagnostics().snapshot().stage);
    assertTrue(
        status.stream().anyMatch(s -> s.contains(UiText.text("启动失败"))));
    assertTrue(new ConfigStore(app).isStartupRecoveryRequested());
    assertTrue(controller.isRestartBlocked() || !controller.canAutoRestart());
  }

  @Test
  public void manualStartHitsTheSameToolsGate() throws Exception {
    boot.ready = true;
    List<String> status = new ArrayList<>();
    // Diagnóstico de flake (agregado 25 suítes/178): status carrega o MOTIVO da
    // rejeição (só texto de UI, sem credencial) para a próxima falha se
    // auto-identificar (qual gate barrou a admissão).
    assertTrue("admissão manual deve passar; status=" + status,
        controller.startWeb(status::add));
    runQueuedWorker();
    assertEquals("nenhum node pode ser lançado", 0, boot.execLaunches.get());
    assertEquals(1, controller.getWebGeneration());
    assertEquals(
        UiText.text("检查随包运行工具"), controller.startupDiagnostics().snapshot().stage);
    assertTrue(
        status.stream().anyMatch(s -> s.contains(UiText.text("启动失败"))));
    assertTrue(new ConfigStore(app).isStartupRecoveryRequested());
  }
}
