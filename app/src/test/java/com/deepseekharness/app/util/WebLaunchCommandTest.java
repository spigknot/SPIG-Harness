package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import org.junit.Test;

public class WebLaunchCommandTest {
  @Test
  public void capturesGenerationBeforePidSentinelAndExec() {
    String result = WebLaunchCommand.build(false, "zh", "web", 0, 42);
    assertTrue(result.contains("export DSHA_WEB_GENERATION=42"));
    assertTrue(result.startsWith("export PATH=\"/root/dsh-bin:/usr/local/sbin:/usr/local/bin:"));
    assertTrue(result.contains("${PATH:+:$PATH}\" && "));
    assertTrue(result.contains("export DSHA_WORKSPACE_DOCUMENTS=/root/Documents && "));
    assertTrue(result.indexOf("DSHA_WORKSPACE_DOCUMENTS=") < result.indexOf(DshEntrypoint.exec()));
    assertTrue(result.endsWith(DshEntrypoint.exec() + " web --no-open --host 127.0.0.1 --port 0"));
    assertTrue(result.indexOf("echo $$ >") < result.indexOf("[ ! -e"));
    assertTrue(result.indexOf("[ ! -e") < result.indexOf(DshEntrypoint.exec()));
    assertFalse(result.contains("API_KEY"));
    assertTrue(result.contains("${NODE_OPTIONS-}"));
  }

  @Test
  public void sharedCanonicalCreatesOnlyProjetosWithFatalCd() {
    String result =
        WebLaunchCommand.build(false, "zh", "web", 0, 42, "/storage/emulated/0/Projetos");
    assertTrue(result.contains("[ \"${DSHA_SHARED_WORKDIR-}\" = 1 ] || exit 78; "));
    assertTrue(result.contains("[ -d /storage/emulated/0 ] || exit 78; "));
    assertTrue(
        result.contains(
            "[ -d '/storage/emulated/0/Projetos' ] || mkdir -m 0700 '/storage/emulated/0/Projetos' || exit 78; "));
    assertTrue(result.contains("cd '/storage/emulated/0/Projetos' || exit 78"));
    // Sem -p (não cria pais), sem fallback para /root.
    assertFalse(result.contains("mkdir -p"));
    assertFalse(result.contains("cd /root"));
    assertFalse(result.contains("cd '/root' &&"));
    assertTrue(result.contains("echo $$ > " + WebProcSel.PID_WEB));
    assertTrue(result.contains("[ ! -e " + WebProcSel.STOP_SENTINEL + " ] || exit 0;"));
  }

  @Test
  public void privateWorkdirHasFatalCdAndNoMkdirElsewhere() {
    String result = WebLaunchCommand.build(false, "zh", "web", 0, 42, "/root/meu");
    assertTrue(result.contains("cd '/root/meu' || exit 78"));
    assertFalse(result.contains("mkdir"));
    assertFalse(result.contains("DSHA_SHARED_WORKDIR"));
  }

  @Test
  public void legacyFiveArgKeepsPrivateRootFatal() {
    String result = WebLaunchCommand.build(false, "zh", "web", 0, 42);
    assertTrue(result.contains("cd '/root' || exit 78"));
    assertFalse(result.contains("mkdir"));
  }

  @Test
  public void profileAndSettingsRemainQuoted() {
    String result = WebLaunchCommand.build(true, "en", "recovery'; echo injected", 3080, 1);
    assertTrue(result.contains("export DSH_CONFIRM=1"));
    assertTrue(result.contains("--profile " + ShellQuote.arg("recovery'; echo injected")));
    assertThrows(
        IllegalArgumentException.class, () -> WebLaunchCommand.build(true, "en", "web", -1, 1));
    assertThrows(
        IllegalArgumentException.class, () -> WebLaunchCommand.build(true, "en", "web", 65536, 1));
    assertThrows(
        IllegalArgumentException.class, () -> WebLaunchCommand.build(true, "en", "web", 1, -1));
  }
}
