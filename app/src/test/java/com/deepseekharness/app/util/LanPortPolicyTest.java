package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.net.*;
import org.junit.Test;

public final class LanPortPolicyTest {
  @Test
  public void currentPreferenceLeavesTheLegacyOnlyPortAvailable() {
    assertEquals(3081, LanPortPolicy.preferred("com.dsh.client"));
    // The current app shares the fixed local port number 3080 on its usable
    // addresses (per-address sockets, never a wildcard conflicting with the
    // 127.0.0.1:3080 backend). 3082 stays reserved but is no longer preferred.
    assertEquals(3080, LanPortPolicy.preferred("io.github.sunsetrne.dsha"));
    assertEquals(3080, LanPortPolicy.SHARED_PORT);
  }

  @Test
  public void bindEachRefusesHostnamesBeforeAnySocketOpens() throws Exception {
    int port = freeFixedPort();
    try {
      LanPortPolicy.bindEach(port, java.util.List.of("127.0.0.1", "phone.local"));
      fail("a hostname must fail closed without a DNS lookup, not be skipped");
    } catch (java.io.IOException expected) {
      assertTrue(expected.getMessage().contains("LAN_NON_LITERAL"));
    }
    try {
      LanPortPolicy.bindEach(port, java.util.Arrays.asList("127.0.0.1", null));
      fail("a null candidate must fail closed");
    } catch (java.io.IOException expected) {
      assertTrue(expected.getMessage().contains("LAN_NON_LITERAL"));
    }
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
        LanPortPolicy.bindEach(port, java.util.List.of("127.0.0.1"));
        fail("occupied shared port must fail visibly");
      } catch (java.net.BindException expected) {
        // Visible failure carries the port; the owner stays alive.
      }
      assertFalse(owner.isClosed());
    }
    // Distinct-address same-port bind works: per-address sockets share the
    // numeric port without conflicting with each other.
    java.util.List<ServerSocket> bound = null;
    try {
      bound = LanPortPolicy.bindEach(port, java.util.List.of("127.0.0.1"));
      assertTrue(bound.get(0).isBound());
      assertEquals(port, bound.get(0).getLocalPort());
      assertEquals("127.0.0.1", bound.get(0).getInetAddress().getHostAddress());
    } finally {
      closeQuietly(bound);
    }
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
