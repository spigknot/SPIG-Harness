package com.deepseekharness.app;

import static org.junit.Assert.*;

import com.deepseekharness.app.util.LanAddressPolicy.Candidate;
import com.deepseekharness.app.util.LanInterfacePolicy;
import com.deepseekharness.app.util.LanInterfacePolicy.Binding;
import com.deepseekharness.app.util.LanMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** 仅验证策略与重试契约，不启动服务，不代表设备已实现周期重试。 */
public final class LanRebindRetryTest {
  private static final Candidate WIFI = new Candidate("wifi", "192.0.2.1", true, false, false);
  private static final Candidate VPN = new Candidate("vpn", "198.51.100.2", true, false, true);

  private interface Binder {
    boolean acquire(String ip);
  }

  private static final class Refuse implements Binder {
    int calls;

    public boolean acquire(String ip) {
      calls++;
      throw new AssertionError("unexpected fallback");
    }
  }

  private static final class Memory implements Binder {
    final List<String> requests = new ArrayList<>();
    boolean busyVpn;

    public boolean acquire(String ip) {
      requests.add(ip);
      return !(busyVpn && VPN.address().equals(ip));
    }
  }

  // 手动推进一个周期；仅持有地址字符串。保留已出队的回调以验证停止屏障。
  private static final class Run implements AutoCloseable {
    final Set<String> held = new LinkedHashSet<>();
    List<Candidate> observed = List.of(WIFI);
    Runnable next;
    boolean closed;
    int polls;

    void start(Binder binder) {
      if (closed || next != null || !(binder instanceof Memory memory)) {
        throw new IllegalStateException("memory binder required before start");
      }
      next = () -> reconcile(memory);
      next.run();
    }

    private void reconcile(Memory binder) {
      if (closed) return;
      polls++;
      if (observed == null) return;
      var desired = LanInterfacePolicy.resolve(observed, LanMode.OPEN, Map.of());
      var plan = LanInterfacePolicy.diff(desired, held);
      held.removeAll(plan.gone());
      for (Binding binding : plan.fresh()) {
        if (binder.acquire(binding.ip())) held.add(binding.ip());
      }
    }

    @Override
    public void close() {
      closed = true;
      next = null;
      held.clear();
    }
  }

  @Test
  public void vpnArrivalRetriesOnlyTheMissingAddress() {
    Memory memory = new Memory();
    try (Run run = new Run()) {
      run.start(memory);
      assertEquals(List.of(WIFI.address()), memory.requests);
      run.observed = List.of(WIFI, VPN);
      memory.busyVpn = true;
      run.next.run();
      assertEquals(Set.of(WIFI.address()), run.held);
      memory.busyVpn = false;
      run.next.run();
      run.next.run();
      assertEquals(List.of(WIFI.address(), VPN.address(), VPN.address()), memory.requests);
      assertEquals(Set.of(WIFI.address(), VPN.address()), run.held);
      run.observed = List.of(WIFI);
      run.next.run();
      assertEquals(Set.of(WIFI.address()), run.held);
    }
  }

  @Test
  public void partialStartupAndUnknownObservationPreserveWifi() {
    Memory memory = new Memory();
    try (Run run = new Run()) {
      run.observed = List.of(WIFI, VPN);
      memory.busyVpn = true;
      run.start(memory);
      run.observed = null;
      run.next.run();
      assertEquals(List.of(WIFI.address(), VPN.address()), memory.requests);
      assertEquals(Set.of(WIFI.address()), run.held);
      run.observed = List.of(WIFI, VPN);
      memory.busyVpn = false;
      run.next.run();
      assertEquals(Set.of(WIFI.address(), VPN.address()), run.held);
      assertEquals(List.of(WIFI.address(), VPN.address(), VPN.address()), memory.requests);
    }
  }

  @Test
  public void stopTimeoutAndExceptionInvalidateEvenDequeuedRetries() {
    verifyCleanup(null);
    verifyCleanup(new java.util.concurrent.TimeoutException());
    verifyCleanup(new IllegalArgumentException());
  }

  private static void verifyCleanup(Exception failure) {
    Memory memory = new Memory();
    Run run = new Run();
    Runnable dequeued = null;
    try (run) {
      run.start(memory);
      run.observed = List.of(WIFI, VPN);
      memory.busyVpn = true;
      run.next.run();
      dequeued = run.next;
      if (failure != null) throw failure;
    } catch (Exception expected) {
      assertSame(failure, expected);
    }
    assertNull(run.next);
    assertNotNull(dequeued);
    memory.busyVpn = false;
    dequeued.run();
    assertThrows(IllegalStateException.class, () -> run.start(memory));
    assertTrue(run.held.isEmpty());
    assertEquals(2, run.polls);
    assertEquals(List.of(WIFI.address(), VPN.address()), memory.requests);
  }

  @Test
  public void missingOrWrongBinderStopsBeforeDiscoveryAndScheduling() {
    Refuse sentinel = new Refuse();
    try (Run run = new Run()) {
      assertThrows(IllegalStateException.class, () -> run.start(sentinel));
      assertThrows(IllegalStateException.class, () -> run.start(null));
      assertEquals(0, sentinel.calls);
      assertEquals(0, run.polls);
      assertNull(run.next);
    }
  }
}
