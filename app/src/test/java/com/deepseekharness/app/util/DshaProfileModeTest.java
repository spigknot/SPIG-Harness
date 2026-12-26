package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** Escolha de perfil: oficial DSH por padrão, DSHA móvel por opção (reversível). */
public class DshaProfileModeTest {
  private static final String EXPERIMENTAL = "@deepseek-ai/dsh-experimental-auto-review";
  private static final String WRAPPER = "dsh-auto-review";

  @Test
  public void officialBundlesAreTheTwoUpstreamOnes() {
    assertEquals(
        List.of("@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app"),
        DshaProfileMode.officialBundles());
  }

  @Test
  public void bulkCoversAllSignedWithoutExperimentalThreat() {
    List<String> bulk = DshaProfileMode.bulkNames(List.of());
    assertEquals(BuiltinPluginRegistry.SIGNED.size(), bulk.size());
    assertTrue(bulk.containsAll(BuiltinPluginRegistry.SIGNED));
    List<String> withExperimental = DshaProfileMode.bulkNames(List.of(EXPERIMENTAL));
    assertEquals(bulk.size(), withExperimental.size());
    assertFalse(withExperimental.contains(WRAPPER));
    assertTrue(withExperimental.contains("spig-dsh-toolkit"));
    assertTrue(withExperimental.contains("dsh-app-integration"));
  }

  @Test
  public void kindOfOfficialOnly() {
    assertEquals(
        DshaProfileMode.Kind.OFFICIAL,
        DshaProfileMode.kindOf(List.of("@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app")));
  }

  @Test
  public void kindOfOfficialPlusUserPluginStaysOfficial() {
    assertEquals(
        DshaProfileMode.Kind.OFFICIAL,
        DshaProfileMode.kindOf(
            List.of("@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app", "user-thirds")));
  }

  @Test
  public void kindOfFullDsha() {
    List<String> bundles = new ArrayList<>(DshaProfileMode.officialBundles());
    bundles.addAll(DshaProfileMode.bulkNames(List.of()));
    assertEquals(DshaProfileMode.Kind.DSHA, DshaProfileMode.kindOf(bundles));
  }

  @Test
  public void kindOfMissingOfficialIsBroken() {
    assertEquals(DshaProfileMode.Kind.BROKEN, DshaProfileMode.kindOf(List.of("spig-dsh-toolkit")));
    assertEquals(DshaProfileMode.Kind.BROKEN, DshaProfileMode.kindOf(List.of()));
  }

  @Test
  public void kindOfMixedIsCustom() {
    assertEquals(
        DshaProfileMode.Kind.CUSTOM,
        DshaProfileMode.kindOf(
            List.of(
                "@deepseek-ai/dsh-base",
                "@deepseek-ai/dsh-web-app",
                "spig-dsh-toolkit",
                "user-thirds")));
  }

  @Test
  public void kindOfExperimentalAloneStaysOfficial() {
    assertEquals(
        DshaProfileMode.Kind.OFFICIAL,
        DshaProfileMode.kindOf(
            List.of("@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app", EXPERIMENTAL)));
  }

  @Test
  public void normalizeModeFailClosedToOfficial() {
    assertEquals(DshaProfileMode.MODE_OFFICIAL, DshaProfileMode.normalizeMode(null));
    assertEquals(DshaProfileMode.MODE_OFFICIAL, DshaProfileMode.normalizeMode(""));
    assertEquals(DshaProfileMode.MODE_OFFICIAL, DshaProfileMode.normalizeMode("whatever"));
    assertEquals(DshaProfileMode.MODE_DSHA, DshaProfileMode.normalizeMode("dsha"));
    assertEquals(DshaProfileMode.MODE_DSHA, DshaProfileMode.normalizeMode(" DSHA "));
  }

  @Test
  public void predicates() {
    assertTrue(DshaProfileMode.isOfficialBundle("@deepseek-ai/dsh-web-app"));
    assertTrue(DshaProfileMode.isDshaSigned("spig-dsh-toolkit"));
    assertTrue(DshaProfileMode.isDshaSigned("@qoder-ai/better-harness"));
    assertFalse(DshaProfileMode.isDshaSigned("dsh-web-mobile"));
    assertTrue(DshaProfileMode.isDshaSigned("dsh-app-integration"));
    assertFalse(DshaProfileMode.isDshaSigned("@deepseek-ai/dsh-base"));
    assertFalse(DshaProfileMode.isDshaSigned("user-thirds"));
    assertFalse(DshaProfileMode.isDshaSigned(null));
  }
}
