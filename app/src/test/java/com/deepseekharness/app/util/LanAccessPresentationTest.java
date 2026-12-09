package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public final class LanAccessPresentationTest {
  private static final LanAddressPolicy.Discovery ADDRESSES =
      new LanAddressPolicy.Discovery(
          List.of("192.168.1.2", "10.2.0.2"),
          List.of(),
          LanAddressPolicy.Failure.NONE);

  private static LanAccessPresentation capture(
      boolean enabled,
      boolean permission,
      long generation,
      boolean auth,
      int port,
      LanAddressPolicy.Discovery discovery,
      List<String> bound) {
    return LanAccessPresentation.capture(enabled, permission, generation, auth, port, discovery, bound);
  }

  @Test
  public void disabledAndPermissionStatesNeverPublishEvenWhenOldListenerWasBound() {
    var bound = List.of("192.168.1.2");
    var disabled = capture(false, true, 7, true, 3082, ADDRESSES, bound);
    assertEquals(LanAccessPresentation.State.DISABLED, disabled.state);
    assertTrue(disabled.services.isEmpty());
    var denied = capture(true, false, 7, true, 3082, ADDRESSES, bound);
    assertEquals(LanAccessPresentation.State.PERMISSION_REQUIRED, denied.state);
    assertTrue(denied.services.isEmpty());
  }

  @Test
  public void currentGenerationAndAuthenticationAndHeldListenerAreAllRequired() {
    assertEquals(
        LanAccessPresentation.State.WAITING_AUTH,
        capture(true, true, 0, true, 3082, ADDRESSES, List.of("192.168.1.2")).state);
    assertEquals(
        LanAccessPresentation.State.WAITING_AUTH,
        capture(true, true, 7, false, 3082, ADDRESSES, List.of("192.168.1.2")).state);
    for (int port : new int[] {0, -1, 65536}) {
      var waiting = capture(true, true, 7, true, port, ADDRESSES, List.of());
      assertEquals(LanAccessPresentation.State.LISTENER_UNAVAILABLE, waiting.state);
      assertTrue(waiting.services.isEmpty());
    }
  }

  @Test
  public void onlyBoundAddressesBecomeServiceUrlsIncludingPublicAndIpv6() {
    var ready =
        capture(
            true,
            true,
            7,
            true,
            49231,
            ADDRESSES,
            List.of("192.168.1.2", "10.20.30.40", "203.0.113.5", "2001:db8::2", "fd00::1"));
    assertEquals(LanAccessPresentation.State.READY, ready.state);
    assertEquals(
        List.of(
            "http://192.168.1.2:49231/",
            "http://10.20.30.40:49231/",
            "http://203.0.113.5:49231/",
            "http://[2001:db8::2]:49231/",
            "http://[fd00::1]:49231/"),
        ready.services);
    assertTrue(ready.stillOffers(7, "http://10.20.30.40:49231/"));
    assertTrue(ready.stillOffers(7, "http://[2001:db8::2]:49231/"));
    assertFalse(ready.stillOffers(8, "http://10.20.30.40:49231/"));
    assertFalse(ready.stillOffers(7, "http://10.20.30.40:3082/"));
  }

  @Test
  public void unboundDiscoveryAddressesAreNeverOfferedAsUrls() {
    // Even when discovery sees addresses, only held listener addresses publish.
    var waiting =
        capture(true, true, 7, true, 49231, ADDRESSES, List.of());
    assertEquals(LanAccessPresentation.State.NO_ADDRESS, waiting.state);
    assertTrue(waiting.services.isEmpty());
  }

  @Test
  public void failureAndMissingAddressStatesRemainDistinct() {
    assertEquals(
        LanAccessPresentation.State.DISCOVERY_FAILED,
        capture(true, true, 7, true, 3082, null, List.of()).state);
    assertEquals(
        LanAccessPresentation.State.DISCOVERY_FAILED,
        capture(
                true,
                true,
                7,
                true,
                3082,
                new LanAddressPolicy.Discovery(
                    List.of(), List.of(), LanAddressPolicy.Failure.INTERFACES),
                List.of())
            .state);
    assertEquals(
        LanAccessPresentation.State.DISCOVERY_DENIED,
        capture(
                true,
                true,
                7,
                true,
                3082,
                new LanAddressPolicy.Discovery(
                    List.of(), List.of(), LanAddressPolicy.Failure.PERMISSION),
                List.of())
            .state);
    assertEquals(
        LanAccessPresentation.State.NO_ADDRESS,
        capture(
                true,
                true,
                7,
                true,
                3082,
                new LanAddressPolicy.Discovery(List.of(), List.of(), LanAddressPolicy.Failure.NONE),
                List.of())
            .state);
  }

  @Test
  public void boundListCannotInjectHostnameLoopbackTokenOrUnbracketedIpv6() {
    var snapshot =
        capture(
            true,
            true,
            7,
            true,
            49231,
            ADDRESSES,
            List.of(
                "evil.invalid",
                "192.168.1.2:80",
                "192.168.1.2/?token=secret",
                "127.0.0.1",
                "192.168.1.2",
                "2001:db8::2",
                "2001:db8::2",
                "not-a-literal"));
    assertEquals(
        List.of("http://192.168.1.2:49231/", "http://[2001:db8::2]:49231/"),
        snapshot.services);
    assertFalse(snapshot.services.toString().contains("token"));
  }

  @Test
  public void changedSettingsAddressOrListenerRevokesPreviouslyOfferedLink() {
    String old = "http://192.168.1.2:3082/";
    assertFalse(
        capture(false, true, 7, true, 3082, ADDRESSES, List.of("192.168.1.2")).stillOffers(7, old));
    assertFalse(
        capture(true, false, 7, true, 3082, ADDRESSES, List.of("192.168.1.2")).stillOffers(7, old));
    assertFalse(
        capture(true, true, 7, true, 0, ADDRESSES, List.of()).stillOffers(7, old));
    assertFalse(
        capture(
                true,
                true,
                7,
                true,
                3082,
                new LanAddressPolicy.Discovery(
                    List.of("192.168.2.2"), List.of(), LanAddressPolicy.Failure.NONE),
                List.of("192.168.2.2"))
            .stillOffers(7, old));
  }
}
