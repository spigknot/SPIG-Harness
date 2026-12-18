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
    assertTrue(
        result.contains(
            "[ \"${DSHA_SHARED_WORKDIR-}\" = 1 ] || { echo 'DSHA_WORKDIR_NEEDS_PERMISSION"));
    assertTrue(
        result.contains("[ -d /storage/emulated/0 ] || { echo 'DSHA_WORKDIR_PARENT_MISSING"));
    assertTrue(
        result.contains("[ ! -L '/storage/emulated/0/Projetos' ] || { echo 'DSHA_WORKDIR_LINK"));
    assertTrue(
        result.contains(
            "[ -e '/storage/emulated/0/Projetos' ] || mkdir -m 0700 '/storage/emulated/0/Projetos' || { echo 'DSHA_WORKDIR_CREATE_FAILED"));
    assertTrue(
        result.contains("export DSHA_DEFAULT_WORKSPACE='/storage/emulated/0/Projetos' && "));
    assertTrue(
        result.indexOf("DSHA_DEFAULT_WORKSPACE=") < result.indexOf(DshEntrypoint.exec()));
    assertTrue(
        result.contains("cd '/storage/emulated/0/Projetos' || { echo 'DSHA_WORKDIR_CD_FAILED"));
    // Sem -p (não cria pais), sem fallback para /root, sem seguir link em silêncio.
    assertFalse(result.contains("mkdir -p"));
    assertFalse(result.contains("cd /root"));
    assertFalse(result.contains("cd '/root' &&"));
    assertTrue(result.contains("echo $$ > " + WebProcSel.PID_WEB));
    assertTrue(result.contains("[ ! -e " + WebProcSel.STOP_SENTINEL + " ] || exit 0;"));
  }

  @Test
  public void anySharedHasEnvGateBeforeCdWithoutMkdirElsewhere() {
    for (String shared :
        new String[] {
          "/storage/emulated/0/Projetos/sub", "/storage/emulated/0/outro", "/sdcard/qualquer"
        }) {
      String result = WebLaunchCommand.build(false, "zh", "web", 0, 42, shared);
      String canon = SigSharedWorkdir.canonicalize(shared);
      int gateAt = result.indexOf("[ \"${DSHA_SHARED_WORKDIR-}\" = 1 ]");
      int cdAt = result.indexOf("cd '" + canon + "'");
      assertTrue(result.contains("export DSHA_DEFAULT_WORKSPACE='" + canon + "' && "));
      assertTrue("gate antes do cd para " + shared, gateAt >= 0 && cdAt > gateAt);
      assertTrue(result.contains("DSHA_WORKDIR_NEEDS_PERMISSION"));
      assertFalse("sem mkdir fora do canonico para " + shared, result.contains("mkdir"));
      assertFalse(result.contains("cd /root"));
    }
  }

  @Test
  public void privateWorkdirHasFatalCdAndNoMkdirElsewhere() {
    String result = WebLaunchCommand.build(false, "zh", "web", 0, 42, "/root/meu");
    assertTrue(result.contains("cd '/root/meu' || { echo 'DSHA_WORKDIR_CD_FAILED"));
    assertFalse(result.contains("mkdir"));
    assertFalse(result.contains("DSHA_SHARED_WORKDIR"));
    assertFalse(result.contains("DSHA_DEFAULT_WORKSPACE"));
  }

  @Test
  public void legacyFiveArgKeepsPrivateRootFatal() {
    String result = WebLaunchCommand.build(false, "zh", "web", 0, 42);
    assertTrue(result.contains("cd '/root' || { echo 'DSHA_WORKDIR_CD_FAILED"));
    assertFalse(result.contains("mkdir"));
    assertFalse(result.contains("DSHA_DEFAULT_WORKSPACE"));
  }

  @Test
  public void controlCharsAndRelativeAreRejectedAtLaunch() {
    for (String bad : new String[] {"/root/a\nb", "/root/a\rb", "/root/a\0b", "relative"}) {
      assertThrows(
          IllegalArgumentException.class,
          () -> WebLaunchCommand.build(false, "zh", "web", 0, 1, bad));
    }
    assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.checkImport("relative"));
    assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.checkImport("/root/a\nb"));
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.checkImport("/sdcard/Projetos"));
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
