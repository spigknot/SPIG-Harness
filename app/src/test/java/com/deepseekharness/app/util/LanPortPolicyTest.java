package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.net.*;
import java.util.concurrent.*;
import org.junit.Test;

public final class LanPortPolicyTest {
  @Test
  public void currentPreferenceLeavesTheLegacyOnlyPortAvailable() {
    assertEquals(3081, LanPortPolicy.preferred("com.dsh.client"));
    // The current app shares the fixed local port number 3080 on its LAN
    // addresses (per-address sockets, never a wildcard conflicting with the
    // 127.0.0.1:3080 backend). 3082 stays reserved but is no longer preferred.
    assertEquals(3080, LanPortPolicy.preferred("io.github.sunsetrne.dsha"));
    assertEquals(3080, LanPortPolicy.SHARED_PORT);
  }

  @Test
  public void sharedPortBindListKeepsOnlyPrivateIpv4Candidates() {
    assertEquals(
        java.util.List.of("192.168.1.5", "10.0.0.7", "100.64.0.5"),
        LanPortPolicy.lanBindAddresses(
            // Arrays.asList (not List.of) so the null candidate is exercised.
            java.util.Arrays.asList(
                "192.168.1.5",
                "127.0.0.1",
                " 192.168.1.5 ",
                "10.0.0.7",
                "100.64.0.5",
                "8.8.8.8",
                "::1",
                "phone.local",
                "",
                null,
                "192.168.1.5")));
  }

  @Test
  public void bindListKeepsEveryLanAddressButNeverLoopbackOrHostnames() {
    // 127.0.0.1:3080 belongs exclusively to the local backend: the proxy never
    // binds it, even when it is free. Hostnames never enter the bind list
    // either: no DNS can redirect the listen.
    assertEquals(
        java.util.List.of("192.168.1.5", "100.64.0.5"),
        LanPortPolicy.lanBindAddresses(
            java.util.Arrays.asList(
                "127.0.0.1", "192.168.1.5", "phone.local", "100.64.0.5", "8.8.8.8")));
    assertTrue(
        LanPortPolicy.lanBindAddresses(
                java.util.Arrays.asList("127.0.0.1", "8.8.8.8", null, ""))
            .isEmpty());
  }

  @Test
  public void eachIntendedAddressHoldsTheSamePortSimultaneously() throws Exception {
    int port = freeFixedPort();
    java.util.List<ServerSocket> bound = null;
    try {
      bound =
          LanPortPolicy.bindEach(port, java.util.List.of("127.0.0.1", "127.0.0.2"));
      assertEquals(2, bound.size());
      for (ServerSocket ss : bound) {
        assertTrue(ss.isBound());
        assertEquals(port, ss.getLocalPort());
      }
      assertEquals("127.0.0.1", bound.get(0).getInetAddress().getHostAddress());
      assertEquals("127.0.0.2", bound.get(1).getInetAddress().getHostAddress());
    } finally {
      closeQuietly(bound);
    }
  }

  @Test
  public void busyAddressIsSkippedWhileOthersStillBind() throws Exception {
    int port = freeFixedPort();
    ServerSocket owner = null;
    java.util.List<ServerSocket> bound = null;
    try {
      owner = new ServerSocket();
      owner.setReuseAddress(true);
      owner.bind(new InetSocketAddress("127.0.0.1", port));
      bound = LanPortPolicy.bindEach(port, java.util.List.of("127.0.0.1", "127.0.0.2"));
      assertEquals(1, bound.size());
      assertEquals("127.0.0.2", bound.get(0).getInetAddress().getHostAddress());
      assertFalse(owner.isClosed());
    } finally {
      closeQuietly(bound);
      closeQuietly(owner);
    }
  }

  @Test
  public void perAddressSharedPortBindFailsVisiblyWithoutKillingOrFallingBack()
      throws Exception {
    int port = freeFixedPort();
    try (ServerSocket owner = new ServerSocket()) {
      owner.setReuseAddress(true);
      owner.bind(new InetSocketAddress("127.0.0.1", port));
      try {
        LanPortPolicy.bindOnAddresses(port, java.util.List.of("127.0.0.1"));
        fail("occupied shared port must fail visibly");
      } catch (java.net.BindException expected) {
        // Visible failure carries the port; the owner stays alive.
      }
      assertFalse(owner.isClosed());
    }
    // Distinct-address same-port bind works: per-address sockets share the
    // numeric port without conflicting with each other.
    try (ServerSocket bound =
        LanPortPolicy.bindOnAddresses(port, java.util.List.of("127.0.0.1"))) {
      assertTrue(bound.isBound());
      assertEquals(port, bound.getLocalPort());
      assertEquals("127.0.0.1", bound.getInetAddress().getHostAddress());
    }
  }

  @Test
  public void occupiedPreferenceFallsBackToAHeldKernelPort() throws Exception {
    try (ServerSocket owner = new ServerSocket(0, 8, InetAddress.getByName("0.0.0.0"))) {
      int preferred = owner.getLocalPort();
      try (ServerSocket actual = LanPortPolicy.bind(preferred)) {
        assertNotEquals(preferred, actual.getLocalPort());
        assertTrue(actual.isBound());
        assertEquals("0.0.0.0", actual.getInetAddress().getHostAddress());
        assertThrows(
            BridgePortPolicy.Exhausted.class,
            () -> BridgePortPolicy.bind(new int[] {actual.getLocalPort()}));
        assertFalse(owner.isClosed());
      }
    }
  }

  @Test
  public void twoContendersBindSeparateListenersWithoutAProbeRace() throws Exception {
    // 临时端口释放后会被系统重新分配；同进程其他测试的 bind(0) 可能正好拿到它，
    // 于是两个竞争者都只能回退，CI run 41 attempt 1 就是这样偶发失败的。
    // 这里改用临时端口段以外的固定候选端口，避免被自动分配走；仍保留几次重试，
    // 覆盖并行测试/外部进程恰巧占用候选端口的情况。
    for (int attempt = 1; attempt <= 5; attempt++) {
      int preferred = freeFixedPort();
      ExecutorService workers = Executors.newFixedThreadPool(2);
      CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1);
      Callable<ServerSocket> bind =
          () -> {
            ready.countDown();
            go.await();
            return LanPortPolicy.bind(preferred);
          };
      Future<ServerSocket> first = workers.submit(bind), second = workers.submit(bind);
      ServerSocket a = null, b = null;
      try {
        assertTrue(ready.await(3, TimeUnit.SECONDS));
        go.countDown();
        a = first.get(3, TimeUnit.SECONDS);
        b = second.get(3, TimeUnit.SECONDS);
        if (a.getLocalPort() != preferred && b.getLocalPort() != preferred) continue;
        assertNotEquals(a.getLocalPort(), b.getLocalPort());
        assertTrue(a.getLocalPort() == preferred ^ b.getLocalPort() == preferred);
        return;
      } finally {
        closeQuietly(a);
        closeQuietly(b);
        workers.shutdownNow();
      }
    }
    fail("preferred port was taken by another process in every attempt");
  }

  /** 从固定候选段取一个当前空闲端口；监听套接字关闭后不会留下 TIME_WAIT。 */
  private static int freeFixedPort() throws Exception {
    for (int port = 20100; port <= 20199; port++) {
      try (ServerSocket candidate = new ServerSocket()) {
        candidate.setReuseAddress(true);
        candidate.bind(new InetSocketAddress("0.0.0.0", port));
        return port;
      } catch (BindException busy) {
        // 候选端口被占用，继续试下一个。
      }
    }
    throw new IllegalStateException("NO_FIXED_TEST_PORT");
  }

  private static void closeQuietly(ServerSocket socket) {
    if (socket == null) return;
    try {
      socket.close();
    } catch (Exception ignored) {
      // 测试清理失败不应掩盖断言结果。
    }
  }

  private static void closeQuietly(java.util.List<ServerSocket> sockets) {
    if (sockets == null) return;
    for (ServerSocket socket : sockets) closeQuietly(socket);
  }
}
