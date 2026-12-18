package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.io.Closeable;
import java.io.IOException;
import java.net.BindException;
import java.util.List;
import org.junit.Test;

/** 仅内存资源；不加载代理或端口绑定实现。 */
public final class LanBindingBatchTest {
  private static final String FIRST = "192.0.2.1";
  private static final String SECOND = "198.51.100.2";

  private static final class Lease implements Closeable {
    int closed;

    @Override
    public void close() {
      closed++;
    }
  }

  @Test
  public void laterFailureReleasesPreviousLeasesAndPropagatesOriginalCause() {
    Lease first = new Lease();
    IOException failure = new IOException("synthetic");
    assertSame(
        failure,
        assertThrows(
            IOException.class,
            () ->
                LanBindingBatch.acquire(
                    List.of(FIRST, SECOND),
                    ip -> {
                      if (ip.equals(SECOND)) throw failure;
                      return first;
                    })));
    assertEquals("failed batch must not leave a lease behind", 1, first.closed);
  }

  @Test
  public void closingFailureCannotMaskAcquisitionFailureOrPreventOtherCleanup() {
    Lease second = new Lease();
    var failure = new SecurityException("synthetic");
    var closeFailure = new IOException("synthetic close");
    Closeable broken =
        () -> {
          throw closeFailure;
        };
    assertSame(
        failure,
        assertThrows(
            SecurityException.class,
            () ->
                LanBindingBatch.acquire(
                    List.of(FIRST, SECOND, "203.0.113.3"),
                    ip -> {
                      if (ip.equals(FIRST)) return broken;
                      if (ip.equals(SECOND)) return second;
                      throw failure;
                    })));
    assertArrayEquals(new Throwable[] {closeFailure}, failure.getSuppressed());
    assertEquals(1, second.closed);
  }

  @Test
  public void invalidAddressNeverReachesOpenerAndRollsBackEarlierSuccess() {
    Lease first = new Lease();
    assertThrows(
        IOException.class,
        () ->
            LanBindingBatch.acquire(
                List.of(FIRST, "invalid.example"),
                ip -> {
                  assertEquals(FIRST, ip);
                  return first;
                }));
    assertEquals(1, first.closed);
  }

  @Test
  public void busyEntryDoesNotTakeOwnershipAwayFromCaller() throws IOException {
    Lease first = new Lease();
    BindException busy = new BindException("synthetic");
    var result =
        LanBindingBatch.acquire(
            List.of(FIRST, SECOND),
            ip -> {
              if (ip.equals(SECOND)) throw busy;
              return first;
            });
    assertEquals(List.of(first), result);
    assertEquals(0, first.closed);
    result.get(0).close();
    assertEquals(1, first.closed);
    assertSame(
        busy,
        assertThrows(
            BindException.class,
            () ->
                LanBindingBatch.acquire(
                    List.of(SECOND),
                    ip -> {
                      throw busy;
                    })));
  }
}
