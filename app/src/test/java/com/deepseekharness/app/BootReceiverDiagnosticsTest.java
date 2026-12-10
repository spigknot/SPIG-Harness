package com.deepseekharness.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.job.JobScheduler;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.DiagnosticLog;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowLog;

/**
 * Diagnóstico debug-only do BootReceiver (sem mudar ordem/lógica, sem relançar):
 * cada broadcast deixa entrada + (pré-seção ok) + decisão + (falha), só com
 * enums/inteiros. Ausência de linha NÃO prova ausência de entrega (buffer do
 * logcat gira); presença prova. Sem action arbitrária, paths ou credenciais.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public final class BootReceiverDiagnosticsTest {
  @Implements(value = DiagnosticLog.class, isInAndroidSdk = false)
  public static final class Log {
    static final List<String> entries = new ArrayList<>();

    @Implementation
    protected static void record(Context context, String stage, String message) {
      entries.add(stage + " " + message);
    }
  }

  /** Simula JobScheduler indisponível/transiente no boot inicial. */
  static final class ThrowingSchedulerContext extends ContextWrapper {
    ThrowingSchedulerContext(Context base) {
      super(base);
    }

    @Override
    public Object getSystemService(String name) {
      if (JobScheduler.class.getName().equals(name)
          || Context.JOB_SCHEDULER_SERVICE.equals(name)) {
        throw new RuntimeException("SIMULATED_SCHEDULER");
      }
      return super.getSystemService(name);
    }
  }

  private Context app;
  private ConfigStore config;

  private static List<String> bootLines() {
    List<String> out = new ArrayList<>();
    for (ShadowLog.LogItem item : ShadowLog.getLogsForTag("DSHA")) {
      if (item.msg != null && item.msg.startsWith("BOOT_RECEIVE")) out.add(item.msg);
    }
    return out;
  }

  @Before
  public void prepare() {
    app = RuntimeEnvironment.getApplication();
    config = new ConfigStore(app);
    Log.entries.clear();
    ShadowLog.clear();
  }

  @After
  public void close() {
    Log.entries.clear();
    ShadowLog.clear();
  }

  private void receive(String action) {
    new BootReceiver()
        .onReceive(app, new Intent(action == null ? "com.example.NONE" : action));
  }

  @Test
  public void bootCompletedEnabledWelcomedTriesForeground() {
    config.setBackgroundStartOnBoot(true);
    config.setWelcomed(true);
    receive(Intent.ACTION_BOOT_COMPLETED);
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 3, lines.size());
    assertTrue(lines.get(0).startsWith("BOOT_RECEIVE ENTRY kind=BOOT"));
    assertTrue(lines.get(1).startsWith("BOOT_RECEIVE PREBOOT ok=1"));
    assertTrue(lines.get(2).startsWith("BOOT_RECEIVE DECISION outcome=TRY_FOREGROUND"));
    assertTrue(lines.get(2).contains("enabled=1"));
    assertTrue(lines.get(2).contains("welcomed=1"));
    assertTrue(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void bootCompletedOptedOutIsIgnoredWithoutArming() {
    config.setBackgroundStartOnBoot(false);
    config.setWelcomed(true);
    receive(Intent.ACTION_BOOT_COMPLETED);
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 3, lines.size());
    assertTrue(lines.get(2).startsWith("BOOT_RECEIVE DECISION outcome=IGNORE"));
    assertTrue("lines=" + lines, lines.get(2).contains("enabled=0"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void bootCompletedWithoutWelcomeIsIgnored() {
    config.setBackgroundStartOnBoot(true);
    config.setWelcomed(false);
    receive(Intent.ACTION_BOOT_COMPLETED);
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 3, lines.size());
    assertTrue(lines.get(2).startsWith("BOOT_RECEIVE DECISION outcome=IGNORE"));
    assertTrue("lines=" + lines, lines.get(2).contains("welcomed=0"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void lockedBootDefersWithoutTouchingPrefsOrForeground() {
    receive(Intent.ACTION_LOCKED_BOOT_COMPLETED);
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 1, lines.size());
    assertTrue(lines.get(0).startsWith("BOOT_RECEIVE ENTRY kind=LOCKED"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void packageReplacedKeepsMaintenancePathWithoutArming() {
    config.setBackgroundStartOnBoot(true);
    config.setWelcomed(true);
    receive(Intent.ACTION_MY_PACKAGE_REPLACED);
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 3, lines.size());
    assertTrue(lines.get(0).startsWith("BOOT_RECEIVE ENTRY kind=REPLACED"));
    assertTrue(lines.get(1).startsWith("BOOT_RECEIVE PREBOOT ok=1"));
    assertTrue(lines.get(2).startsWith("BOOT_RECEIVE DECISION outcome=IGNORE"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void unknownActionIsFilteredAfterEntry() {
    String other = "com.example.UNRELATED_" + System.nanoTime();
    new BootReceiver().onReceive(app, new Intent(other));
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 1, lines.size());
    assertTrue(lines.get(0).startsWith("BOOT_RECEIVE ENTRY kind=OTHER"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void prebootThrowIsDiagnosedWithoutArming() {
    config.setBackgroundStartOnBoot(true);
    config.setWelcomed(true);
    new BootReceiver()
        .onReceive(
            new ThrowingSchedulerContext(app), new Intent(Intent.ACTION_BOOT_COMPLETED));
    List<String> lines = bootLines();
    assertEquals("lines=" + lines, 2, lines.size());
    assertTrue(lines.get(0).startsWith("BOOT_RECEIVE ENTRY kind=BOOT"));
    assertTrue(lines.get(1).startsWith("BOOT_RECEIVE FAIL phase=OUTER"));
    assertFalse(new ConfigStore(app).isBackgroundBootArmed());
  }

  @Test
  public void diagnosticLinesCarryOnlyEnumsAndIntegers() {
    config.setBackgroundStartOnBoot(true);
    config.setWelcomed(true);
    receive(Intent.ACTION_BOOT_COMPLETED);
    List<String> lines = bootLines();
    assertFalse("lines=" + lines, lines.isEmpty());
    for (String line : lines) {
      assertFalse("line=" + line, line.contains("token"));
      assertFalse("line=" + line, line.contains("http"));
      assertFalse("line=" + line, line.contains("Cookie"));
      assertFalse("line=" + line, line.contains("/"));
      assertFalse("line=" + line, line.contains("ACTION_"));
      assertFalse("line=" + line, line.contains("com.example"));
      assertTrue(
          "line=" + line, line.matches("BOOT_RECEIVE [A-Z]+ [a-z]+=\\S+( [a-z]+=\\S+)*"));
    }
  }
}
