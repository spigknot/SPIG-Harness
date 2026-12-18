package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class LanNetworkStateTest {
  @Test
  public void firstObservationAndUnchangedNetworkDoNotRetireConnections() {
    var observation = new AtomicReference<Set<String>>(Set.of("wlan0:5:192.168.0.2"));
    var state = new LanNetworkState(observation::get);
    assertFalse(state.poll());
    assertFalse(state.poll());
    observation.set(Set.of("wlan0:5:192.168.0.3"));
    assertTrue(state.poll());
    assertFalse(state.poll());
  }

  @Test
  public void stablePartialBindRechecksMissingAddressWithoutRetiringConnections() {
    var observation = new AtomicReference<>(Set.of("wifi:5:192.0.2.1", "vpn:7:198.51.100.2"));
    var state = new LanNetworkState(observation::get);
    var wanted =
        java.util.List.of(
            new LanInterfacePolicy.Binding("192.0.2.1", "wifi", LanMode.OPEN),
            new LanInterfacePolicy.Binding("198.51.100.2", "vpn", LanMode.OPEN));
    var held = new java.util.HashSet<>(Set.of("192.0.2.1"));
    assertFalse(state.poll());
    for (int tick = 1; tick <= 10; tick++) {
      var action = state.observe();
      assertNotEquals(
          "stable network must not retire connections", LanNetworkState.Action.CHANGED, action);
      boolean reconcile = action != LanNetworkState.Action.IDLE;
      assertEquals("periodic check at tick " + tick, tick % 5 == 0, reconcile);
      if (reconcile) {
        var plan = LanInterfacePolicy.diff(wanted, held);
        assertEquals(
            tick == 5 ? java.util.List.of(wanted.get(1)) : java.util.List.of(), plan.fresh());
        for (var fresh : plan.fresh()) held.add(fresh.ip());
      }
    }
    assertEquals(Set.of("192.0.2.1", "198.51.100.2"), held);
  }

  @Test
  public void deniedReadsAreIdleAndARealChangeRestartsTheInterval() {
    var observation = new AtomicReference<>(Set.of("wifi:5:192.0.2.1"));
    var state = new LanNetworkState(observation::get);
    assertEquals(LanNetworkState.Action.IDLE, state.observe());
    for (int tick = 1; tick < 5; tick++) assertEquals(LanNetworkState.Action.IDLE, state.observe());
    observation.set(null);
    for (int tick = 0; tick < 10; tick++)
      assertEquals(LanNetworkState.Action.IDLE, state.observe());
    observation.set(Set.of("wifi:5:192.0.2.1", "vpn:7:198.51.100.2"));
    assertEquals(LanNetworkState.Action.CHANGED, state.observe());
    for (int tick = 1; tick < 5; tick++) assertEquals(LanNetworkState.Action.IDLE, state.observe());
    assertEquals(LanNetworkState.Action.RETRY, state.observe());
    observation.set(Set.of());
    assertEquals(LanNetworkState.Action.CHANGED, state.observe());
  }

  @Test
  public void disconnectAndReconnectEachRetireOldConnections() {
    var observation = new AtomicReference<Set<String>>(Set.of("wlan0:5:192.168.0.2"));
    var state = new LanNetworkState(observation::get);
    assertFalse(state.poll());
    observation.set(Set.of());
    assertTrue(state.poll());
    assertFalse(state.poll());
    observation.set(Set.of("wlan0:7:192.168.0.2"));
    assertTrue("interface replacement matters even with the same address", state.poll());
  }

  @Test
  public void deniedInterfaceObservationPreservesTheLastKnownIdentity() {
    var observation = new AtomicReference<Set<String>>(Set.of("wlan0:5:192.168.0.2"));
    var state = new LanNetworkState(observation::get);
    assertFalse(state.poll());
    observation.set(null);
    assertFalse(state.poll());
    observation.set(Set.of("wlan0:5:192.168.0.2"));
    assertFalse(state.poll());
    observation.set(Set.of("eth0:6:10.0.0.2"));
    assertTrue(state.poll());
  }
}
