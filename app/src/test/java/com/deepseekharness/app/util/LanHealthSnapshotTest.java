package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** Read-only diagnosis states: no credentials, tokens, passwords or addresses leak. */
public final class LanHealthSnapshotTest {
  private static LanAddressPolicy.Candidate candidate(String name, String address) {
    return new LanAddressPolicy.Candidate(name, address, true, false, false);
  }

  @Test
  public void unavailableEnumerationKeepsHeldCountWithoutNames() {
    var denied =
        LanHealthSnapshot.capture(
            new LanAddressPolicy.Discovery(
                List.of(), List.of(), LanAddressPolicy.Failure.PERMISSION),
            LanMode.PASSWORD,
            Map.of(),
            List.of("192.168.1.2"));
    assertEquals(LanHealthSnapshot.State.ENUM_UNAVAILABLE, denied.state());
    assertEquals(1, denied.held());
    assertTrue(denied.items().isEmpty());
    var interfaces =
        LanHealthSnapshot.capture(
            new LanAddressPolicy.Discovery(
                List.of(), List.of(), LanAddressPolicy.Failure.INTERFACES),
            LanMode.PASSWORD,
            Map.of(),
            List.of());
    assertEquals(LanHealthSnapshot.State.ENUM_UNAVAILABLE, interfaces.state());
    var missing =
        LanHealthSnapshot.capture(null, LanMode.PASSWORD, Map.of(), List.of());
    assertEquals(LanHealthSnapshot.State.ENUM_UNAVAILABLE, missing.state());
  }

  @Test
  public void zeroCandidatesIsNotAnOffPolicy() {
    var empty =
        LanHealthSnapshot.capture(
            new LanAddressPolicy.Discovery(List.of(), List.of(), LanAddressPolicy.Failure.NONE),
            LanMode.PASSWORD,
            Map.of(),
            List.of());
    assertEquals(LanHealthSnapshot.State.NO_CANDIDATES, empty.state());
    assertEquals(0, empty.wanted());
    assertTrue(empty.offNames().isEmpty());
    assertTrue(empty.refusedNames().isEmpty());
  }

  @Test
  public void switchedOffInterfacesAreReportedByNameWithoutAddresses() {
    var discovery =
        LanAddressPolicy.discover(
            List.of(candidate("wlan0", "192.168.1.2"), candidate("tun0", "100.114.88.45")));
    var allOff =
        LanHealthSnapshot.capture(
            discovery,
            LanMode.PASSWORD,
            Map.of("wlan0", LanMode.OFF, "tun0", LanMode.OFF),
            List.of());
    assertEquals(LanHealthSnapshot.State.ALL_OFF, allOff.state());
    assertEquals(List.of("tun0", "wlan0"), allOff.offNames());
    assertEquals(0, allOff.wanted());
    for (LanHealthSnapshot.Item item : allOff.items())
      assertEquals(LanHealthSnapshot.ItemState.OFF, item.state());
    // A single OFF beside a held interface stays informational, not a failure.
    var mixed =
        LanHealthSnapshot.capture(
            discovery, LanMode.PASSWORD, Map.of("tun0", LanMode.OFF), List.of("192.168.1.2"));
    assertEquals(LanHealthSnapshot.State.OK, mixed.state());
    assertEquals(List.of("tun0"), mixed.offNames());
    assertTrue(mixed.refusedNames().isEmpty());
  }

  @Test
  public void refusedBindIsNamedWithoutClaimingACause() {
    var discovery =
        LanAddressPolicy.discover(
            List.of(candidate("wlan0", "192.168.1.2"), candidate("tun0", "100.114.88.45")));
    var partial =
        LanHealthSnapshot.capture(
            discovery, LanMode.PASSWORD, Map.of(), List.of("192.168.1.2"));
    assertEquals(LanHealthSnapshot.State.PARTIAL, partial.state());
    assertEquals(2, partial.wanted());
    assertEquals(1, partial.held());
    assertEquals(List.of("tun0"), partial.refusedNames());
    assertTrue(partial.offNames().isEmpty());
  }

  @Test
  public void confirmedListeningNeedsEveryWantedAddressHeld() {
    var discovery =
        LanAddressPolicy.discover(
            List.of(candidate("wlan0", "192.168.1.2"), candidate("tun0", "100.114.88.45")));
    var ok =
        LanHealthSnapshot.capture(
            discovery, LanMode.PASSWORD, Map.of(), List.of("192.168.1.2", "100.114.88.45"));
    assertEquals(LanHealthSnapshot.State.OK, ok.state());
    assertEquals(2, ok.wanted());
    assertEquals(2, ok.held());
    assertTrue(ok.refusedNames().isEmpty());
    for (LanHealthSnapshot.Item item : ok.items())
      assertEquals(LanHealthSnapshot.ItemState.HELD, item.state());
  }

  @Test
  public void snapshotCarriesNoNumericAddressOrSecret() {
    var discovery =
        LanAddressPolicy.discover(
            List.of(candidate("wlan0", "192.168.1.2"), candidate("tun0", "100.114.88.45")));
    var snapshot =
        LanHealthSnapshot.capture(
            discovery, LanMode.PASSWORD, Map.of("tun0", LanMode.OFF), List.of("192.168.1.2"));
    String rendered =
        snapshot.state().name()
            + snapshot.wanted()
            + snapshot.held()
            + snapshot.offNames()
            + snapshot.refusedNames()
            + snapshot.items();
    assertFalse(rendered.contains("192.168.1.2"));
    assertFalse(rendered.contains("100.114.88.45"));
    assertFalse(rendered.toLowerCase(java.util.Locale.ROOT).contains("token"));
  }
}
