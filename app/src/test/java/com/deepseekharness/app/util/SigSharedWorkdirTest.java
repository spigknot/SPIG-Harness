package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** SIG compartilhado: default, canonical, permissão fail-closed, destino preservado. */
public class SigSharedWorkdirTest {
  @Test
  public void defaultWorkdirIsSigSharedRoot() {
    assertEquals("/storage/emulated/0/Projetos", Constants.DEFAULT_WORKDIR);
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.SHARED_CANONICAL);
  }

  @Test
  public void aliasCanonicalizesWithoutNewLocation() {
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.canonicalize("/sdcard/Projetos"));
    assertEquals(
        "/storage/emulated/0/Projetos",
        SigSharedWorkdir.canonicalize("/storage/emulated/0/Projetos/"));
    assertEquals(
        "/storage/emulated/0/Projetos/sub", SigSharedWorkdir.canonicalize("/sdcard/Projetos/sub"));
    assertEquals("/storage/emulated/0/qualquer", SigSharedWorkdir.canonicalize("/sdcard/qualquer"));
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.canonicalize(null));
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.canonicalize("   "));
    assertEquals("/root/meu", SigSharedWorkdir.canonicalize("/root/meu"));
    assertEquals("/root/meu", SigSharedWorkdir.canonicalize("/root/meu/"));
  }

  @Test
  public void sharedRequiresPermissionFailClosed() {
    assertTrue(SigSharedWorkdir.isShared("/storage/emulated/0/Projetos"));
    assertTrue(SigSharedWorkdir.isShared("/sdcard/Projetos"));
    assertTrue(SigSharedWorkdir.isShared("/storage/emulated/0/Projetos/sub"));
    assertTrue(SigSharedWorkdir.isShared("/sdcard/qualquer"));
    assertTrue(SigSharedWorkdir.needsPermission("/storage/emulated/0/Projetos", false));
    assertTrue(SigSharedWorkdir.needsPermission("/sdcard/Projetos", false));
    assertFalse(SigSharedWorkdir.needsPermission("/storage/emulated/0/Projetos", true));
    assertFalse(SigSharedWorkdir.needsPermission("/root/deepseek-harness", false));
    assertFalse(SigSharedWorkdir.needsPermission("/root/custom", false));
  }

  @Test
  public void existingChoicesPreserved() {
    assertEquals(
        SigSharedWorkdir.Decision.KEEP_EXISTING,
        SigSharedWorkdir.resolve("/root/deepseek-harness", true).decision);
    assertEquals(
        "/root/deepseek-harness", SigSharedWorkdir.resolve("/root/deepseek-harness", true).workdir);
    assertEquals(
        SigSharedWorkdir.Decision.KEEP_EXISTING,
        SigSharedWorkdir.resolve("/root/custom", false).decision);
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.resolve(null, true).workdir);
  }

  @Test
  public void sharedDestinationIsPreservedNeverCollapsedToDefault() {
    var sub = SigSharedWorkdir.resolve("/storage/emulated/0/Projetos/sub", true);
    assertEquals(SigSharedWorkdir.Decision.USE_SHARED, sub.decision);
    assertEquals("/storage/emulated/0/Projetos/sub", sub.workdir);
    var alias = SigSharedWorkdir.resolve("/sdcard/Projetos/sub", true);
    assertEquals("/storage/emulated/0/Projetos/sub", alias.workdir);
    // Qualquer outro compartilhado preserva o destino explícito, nunca vira Projetos.
    var other = SigSharedWorkdir.resolve("/storage/emulated/0/outro", true);
    assertEquals(SigSharedWorkdir.Decision.USE_SHARED, other.decision);
    assertEquals("/storage/emulated/0/outro", other.workdir);
    var sdcard = SigSharedWorkdir.resolve("/sdcard/qualquer", true);
    assertEquals("/storage/emulated/0/qualquer", sdcard.workdir);
  }

  @Test
  public void controlCharsAreRejectedEverywhere() {
    for (String bad :
        new String[] {
          "/root/a\nb", "/root/a\rb", "/root/a\0b", "/sdcard/a\nb", "/sdcard/a\n", "\0/root", "\r"
        }) {
      assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.canonicalize(bad));
      assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.checkImport(bad));
      assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.resolve(bad, true));
    }
    assertThrows(IllegalArgumentException.class, () -> SigSharedWorkdir.checkImport("relative"));
    assertEquals("/storage/emulated/0/Projetos", SigSharedWorkdir.checkImport(""));
    assertEquals("/root/meu", SigSharedWorkdir.checkImport("/root/meu/"));
  }

  @Test
  public void noSilentPrivateSubstitutionOrDelete() {
    var sharedDenied = SigSharedWorkdir.resolve("/storage/emulated/0/Projetos", false);
    assertEquals(SigSharedWorkdir.Decision.NEED_PERMISSION, sharedDenied.decision);
    // Nunca cai para privado em silêncio quando a entrada era compartilhada.
    assertEquals("/storage/emulated/0/Projetos", sharedDenied.workdir);
    assertFalse(sharedDenied.workdir.startsWith("/root/"));
    var deniedSub = SigSharedWorkdir.resolve("/sdcard/Projetos/sub", false);
    assertEquals(SigSharedWorkdir.Decision.NEED_PERMISSION, deniedSub.decision);
    assertEquals("/storage/emulated/0/Projetos/sub", deniedSub.workdir);
    var sharedGranted = SigSharedWorkdir.resolve("/storage/emulated/0/Projetos", true);
    assertEquals(SigSharedWorkdir.Decision.USE_SHARED, sharedGranted.decision);
    assertEquals("/storage/emulated/0/Projetos", sharedGranted.workdir);
    // Reset de ambiente nunca vai para compartilhado (segredos ficam no privado).
    assertEquals(
        "/root/deepseek-harness",
        SigSharedWorkdir.privateEnvWorkspace("/storage/emulated/0/Projetos"));
    assertEquals("/root/meu", SigSharedWorkdir.privateEnvWorkspace("/root/meu"));
  }
}
