package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Test;

/**
 * Suggestions only: probing never touches the allowlist, prefs or runs. Names
 * are cached per interface+IP with a limited TTL; swaps and renames invalidate
 * (a late result for a stale pair is dropped, never reapplied).
 */
public final class LanTailnetSuggesterTest {
  private DatagramSocket server;
  private Thread serverThread;
  private final AtomicBoolean running = new AtomicBoolean();
  private final Object net = new Object();

  @After
  public void stopServerAndReset() throws Exception {
    running.set(false);
    if (server != null && !server.isClosed()) server.close();
    if (serverThread != null) serverThread.join(2000);
    LanTailnetSuggester.resetForTests();
  }

  private int serve() throws Exception {
    server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
    int port = server.getLocalPort();
    running.set(true);
    serverThread =
        new Thread(
            () -> {
              byte[] buffer = new byte[512];
              while (running.get()) {
                try {
                  DatagramPacket query = new DatagramPacket(buffer, buffer.length);
                  server.receive(query);
                  byte[] request = java.util.Arrays.copyOf(query.getData(), query.getLength());
                  int id = ((request[0] & 0xff) << 8) | (request[1] & 0xff);
                  String qname = LanDns.readQnameForTests(request);
                  int qtype =
                      ((request[request.length - 4] & 0xff) << 8)
                          | (request[request.length - 3] & 0xff);
                  byte[] reply = null;
                  if ("45.88.114.100.in-addr.arpa:12".equals(qname + ":" + qtype))
                    reply =
                        LanDns.buildResponseForTests(
                            id,
                            qname,
                            12,
                            new String[] {"oneplus15.tailnet.ts.net"},
                            new byte[][] {});
                  else if ("oneplus15.tailnet.ts.net:1".equals(qname + ":" + qtype))
                    reply =
                        LanDns.buildResponseForTests(
                            id,
                            qname,
                            1,
                            new String[] {},
                            new byte[][] {{(byte) 100, (byte) 114, 88, 45}});
                  if (reply != null)
                    server.send(
                        new DatagramPacket(
                            reply, reply.length, query.getAddress(), query.getPort()));
                } catch (Exception closed) {
                  return;
                }
              }
            },
            "lan-suggest-fixture");
    serverThread.setDaemon(true);
    serverThread.start();
    return port;
  }

  private static InetSocketAddress dns(int port) throws Exception {
    return new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port);
  }

  @Test
  public void probeAdoptPeekRoundTrip() throws Exception {
    int port = serve();
    List<String> probed =
        LanTailnetSuggester.probe(
            "100.114.88.45", List.of(dns(port)), List.of("tailnet.ts.net"), 1500, null);
    assertEquals(List.of("oneplus15.tailnet.ts.net", "oneplus15"), probed);
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", net, 1_000_000L).isEmpty());
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", probed, 1_000_000L, Set.of("100.114.88.45"), net));
    assertEquals(
        List.of("oneplus15.tailnet.ts.net", "oneplus15"),
        LanTailnetSuggester.peek("tun0", "100.114.88.45", net, 1_000_000L));
  }

  @Test
  public void lateResultAfterSwapIsDropped() throws Exception {
    int port = serve();
    List<String> probed =
        LanTailnetSuggester.probe(
            "100.114.88.45", List.of(dns(port)), List.of("tailnet.ts.net"), 1500, null);
    // The pair moved on before the delayed result arrived: never reapplied.
    assertFalse(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", probed, 1_000_000L, Set.of("100.114.88.99"), net));
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.99", net, 1_000_000L).isEmpty());
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", net, 1_000_000L).isEmpty());
  }

  @Test
  public void entriesExpireAndPruneDropsGoneInterfaces() throws Exception {
    int port = serve();
    List<String> probed =
        LanTailnetSuggester.probe(
            "100.114.88.45", List.of(dns(port)), List.of("tailnet.ts.net"), 1500, null);
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", probed, 1_000_000L, Set.of("100.114.88.45"), net));
    // Past the limited TTL the entry is gone and the address is re-probed.
    assertTrue(
        LanTailnetSuggester.peek(
                "tun0", "100.114.88.45", net, 1_000_000L + LanTailnetSuggester.TTL_MS + 1)
            .isEmpty());
    assertTrue(
        LanTailnetSuggester.adopt(
            "tun0", "100.114.88.45", probed, 2_000_000L, Set.of("100.114.88.45"), net));
    LanTailnetSuggester.prune(Set.of("wlan0"));
    assertTrue(LanTailnetSuggester.peek("tun0", "100.114.88.45", net, 2_000_000L).isEmpty());
  }
}
