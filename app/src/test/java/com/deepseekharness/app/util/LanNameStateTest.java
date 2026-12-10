package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

/**
 * A suggestion row is "already authorized" only when the name sits in the
 * persisted manual table AND the interface actually serves; a name merely
 * present in the field is pending, never authorized.
 */
public final class LanNameStateTest {
  @Test
  public void authorizedRequiresPersistedPlusServing() {
    assertEquals(
        LanTailscaleNames.NameState.AUTHORIZED,
        LanTailscaleNames.classify("oneplus15", List.of("oneplus15"), List.of(), true));
    assertEquals(
        LanTailscaleNames.NameState.SAVED_IDLE,
        LanTailscaleNames.classify("oneplus15", List.of("oneplus15"), List.of(), false));
  }

  @Test
  public void fieldOnlyIsPendingNeverAuthorized() {
    assertEquals(
        LanTailscaleNames.NameState.PENDING,
        LanTailscaleNames.classify("oneplus15", List.of(), List.of("Oneplus15. "), true));
    assertEquals(
        LanTailscaleNames.NameState.PENDING,
        LanTailscaleNames.classify("oneplus15", List.of(), List.of("oneplus15"), false));
    assertEquals(
        LanTailscaleNames.NameState.FRESH,
        LanTailscaleNames.classify("phone.tailnet.ts.net", List.of("oneplus15"), List.of(), true));
  }

  @Test
  public void persistedWinsOverFieldAndGarbageIsFresh() {
    assertEquals(
        LanTailscaleNames.NameState.AUTHORIZED,
        LanTailscaleNames.classify(
            "oneplus15", List.of("oneplus15"), List.of("oneplus15"), true));
    assertEquals(
        LanTailscaleNames.NameState.FRESH, LanTailscaleNames.classify(null, List.of(), List.of(), true));
    assertEquals(
        LanTailscaleNames.NameState.FRESH,
        LanTailscaleNames.classify("bad name!", List.of(), List.of(), true));
  }
}
