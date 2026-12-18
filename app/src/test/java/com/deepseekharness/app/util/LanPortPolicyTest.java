package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.io.Closeable;
import java.io.IOException;
import java.net.BindException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** 仅验证端口选择与内存资源批次，不探测空闲端口；旧字节码仍在宿主隔离名单内。 */
public final class LanPortPolicyTest {
  private static final String WIFI = "192.0.2.1";
  private static final String VPN = "100.64.0.9";

  @Test
  public void currentPreferenceLeavesTheLegacyOnlyPortAvailable() {
    assertEquals(3081, LanPortPolicy.preferred("com.dsh.client"));
    assertEquals(3080, LanPortPolicy.preferred("io.github.sunsetrne.dsha"));
    assertEquals(3080, LanPortPolicy.preferred("dsh.android.client.sig"));
    assertEquals(3080, LanPortPolicy.SHARED_PORT);
    assertFalse(LanPortPolicy.reserved(3080));
    assertTrue(LanPortPolicy.reserved(3081));
    assertTrue(LanPortPolicy.reserved(3082));
  }

  @Test
  public void invalidCandidatesCannotReachTheOpener() {
    for (String bad : Arrays.asList("phone.local", null, "", " 192.0.2.1")) {
      List<String> attempted = new ArrayList<>();
      List<String> closed = new ArrayList<>();
      IOException failure =
          assertThrows(
              IOException.class,
              () ->
                  LanBindingBatch.acquire(
                      Arrays.asList(WIFI, bad, VPN),
                      ip -> {
                        attempted.add(ip);
                        return () -> closed.add(ip);
                      }));
      assertTrue(failure.getMessage().contains("LAN_NON_LITERAL"));
      assertEquals(List.of(WIFI), attempted);
      assertEquals(List.of(WIFI), closed);
    }
  }

  @Test
  public void allSuccessfulLeasesRemainWithCallerInAddressOrder() throws IOException {
    List<String> closed = new ArrayList<>();
    List<Closeable> acquired =
        LanBindingBatch.acquire(List.of(WIFI, VPN), ip -> () -> closed.add(ip));
    assertEquals(2, acquired.size());
    assertTrue(closed.isEmpty());
    for (Closeable lease : acquired) lease.close();
    assertEquals(List.of(WIFI, VPN), closed);
  }

  @Test
  public void busyFirstAddressDoesNotPreventAcquiringTheNext() throws IOException {
    List<String> attempted = new ArrayList<>();
    List<String> closed = new ArrayList<>();
    List<Closeable> acquired =
        LanBindingBatch.acquire(
            List.of(WIFI, VPN),
            ip -> {
              attempted.add(ip);
              if (WIFI.equals(ip)) throw new BindException("busy");
              return () -> closed.add(ip);
            });
    assertEquals(List.of(WIFI, VPN), attempted);
    assertEquals(1, acquired.size());
    assertTrue(closed.isEmpty());
    acquired.get(0).close();
    assertEquals(List.of(VPN), closed);
  }

  @Test
  public void allBusyFailsVisiblyWithoutTryingAnotherAddress() {
    List<String> attempted = new ArrayList<>();
    assertThrows(
        BindException.class,
        () ->
            LanBindingBatch.acquire(
                List.of(WIFI, VPN),
                ip -> {
                  attempted.add(ip);
                  throw new BindException("busy");
                }));
    assertEquals(List.of(WIFI, VPN), attempted);
  }
}
