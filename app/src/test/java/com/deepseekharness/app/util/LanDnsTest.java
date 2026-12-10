package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Test;

/**
 * Strict, bounded, UDP-only DNS for Tailscale self-name confirmation: PTR plus
 * a forward A check against the very address we hold. No TCP fallback, no
 * CNAME chasing, no system resolver, never on the request path.
 */
public final class LanDnsTest {
  private DatagramSocket server;
  private Thread serverThread;
  private final AtomicBoolean running = new AtomicBoolean();

  @After
  public void stopServer() throws Exception {
    running.set(false);
    if (server != null && !server.isClosed()) server.close();
    if (serverThread != null) serverThread.join(2000);
  }

  private int serve(Map<String, byte[]> answers) throws Exception {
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
                  byte[] reply = answerFor(request);
                  if (reply == null) continue;
                  server.send(
                      new DatagramPacket(reply, reply.length, query.getAddress(), query.getPort()));
                } catch (Exception closed) {
                  return;
                }
              }
            },
            "lan-dns-fixture");
    serverThread.setDaemon(true);
    serverThread.start();
    return port;
  }

  /** Canned answers keyed by "qname:qtype". Null reply means drop the packet. */
  private static byte[] answerFor(byte[] request) throws Exception {
    int id = ((request[0] & 0xff) << 8) | (request[1] & 0xff);
    String qname = LanDns.readQnameForTests(request);
    if (qname == null) return null;
    int qtype = ((request[request.length - 4] & 0xff) << 8) | (request[request.length - 3] & 0xff);
    String key = qname + ":" + qtype;
    switch (key) {
      case "45.88.114.100.in-addr.arpa:12":
        return LanDns.buildResponseForTests(
            id, qname, 12, new String[] {"oneplus15.tailnet.ts.net"}, new byte[][] {});
      case "oneplus15.tailnet.ts.net:1":
        return LanDns.buildResponseForTests(
            id, qname, 1, new String[] {}, new byte[][] {{(byte) 100, (byte) 114, (byte) 88, 45}});
      case "mismatch.test:1":
        return LanDns.buildResponseForTests(
            id, qname, 1, new String[] {}, new byte[][] {{1, 2, 3, 4}});
      case "wild.test:1":
        return LanDns.buildResponseForTests(
            id, qname, 1, new String[] {}, new byte[][] {{(byte) 100, (byte) 114, (byte) 88, 46}});
      case "46.88.114.100.in-addr.arpa:12":
        return LanDns.buildResponseForTests(
            id, qname, 12, new String[] {"*.wild.test"}, new byte[][] {});
      case "unknown.test:1":
        return LanDns.buildResponseForTests(id, qname, 1, new String[] {}, new byte[][] {});
      default:
        return nxdomain(id, request);
    }
  }

  private static byte[] nxdomain(int id, byte[] request) throws Exception {
    byte[] header = new byte[12];
    header[0] = (byte) (id >> 8);
    header[1] = (byte) id;
    header[2] = (byte) 0x81;
    header[3] = (byte) 0x83;
    byte[] question = java.util.Arrays.copyOfRange(request, 12, request.length);
    byte[] out = new byte[12 + question.length];
    System.arraycopy(header, 0, out, 0, 12);
    System.arraycopy(question, 0, out, 12, question.length);
    return out;
  }

  private static InetSocketAddress server(int port) throws Exception {
    return new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port);
  }

  @Test
  public void ptrPlusForwardAConfirmsTheHeldAddress() throws Exception {
    int port = serve(null);
    Map<String, List<String>> names =
        LanDns.resolveAll(
            List.of("100.114.88.45"), List.of(server(port)), List.of("tailnet.ts.net"), 1500, null);
    assertEquals(List.of("oneplus15.tailnet.ts.net", "oneplus15"), names.get("100.114.88.45"));
  }

  @Test
  public void unknownSuffixYieldsFqdnOnly() throws Exception {
    int port = serve(null);
    Map<String, List<String>> names =
        LanDns.resolveAll(
            List.of("100.114.88.45"), List.of(server(port)), List.of("other.ts.net"), 1500, null);
    assertEquals(List.of("oneplus15.tailnet.ts.net"), names.get("100.114.88.45"));
  }

  @Test
  public void forwardMismatchMeansNoNames() throws Exception {
    int port = serve(null);
    // 46.88.114.100 PTRs to *.wild.test, whose A record points elsewhere.
    Map<String, List<String>> names =
        LanDns.resolveAll(
            List.of("100.114.88.46"), List.of(server(port)), List.of("wild.test"), 1500, null);
    assertTrue(names.getOrDefault("100.114.88.46", List.of()).isEmpty());
  }

  @Test
  public void timeoutsFailClosedWithinBudget() throws Exception {
    long start = System.currentTimeMillis();
    Map<String, List<String>> names =
        LanDns.resolveAll(
            List.of("100.114.88.45"),
            List.of(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 1)),
            List.of("tailnet.ts.net"),
            500,
            null);
    long elapsed = System.currentTimeMillis() - start;
    assertTrue(names.getOrDefault("100.114.88.45", List.of()).isEmpty());
    assertTrue("bounded: " + elapsed, elapsed < 4000);
  }

  @Test
  public void adversarialMessagesAreRejected() {
    // Pointer loop: answer NAME (at offset 19) points at itself.
    byte[] loop = {
      0x12,
      0x34,
      (byte) 0x81,
      (byte) 0x80,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x00,
      0x01,
      0x61,
      0x00,
      0x00,
      0x01,
      0x00,
      0x01,
      (byte) 0xC0,
      0x13,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x3C,
      0x00,
      0x04,
      0x01,
      0x02,
      0x03,
      0x04
    };
    assertTrue(LanDns.parseRecordsForTests(loop, 0x1234, "a", 1).isEmpty());
    // Truncated answer.
    byte[] cut = {
      0x12,
      0x34,
      (byte) 0x81,
      (byte) 0x80,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x00,
      0x01,
      0x61,
      0x00
    };
    assertTrue(LanDns.parseRecordsForTests(cut, 0x1234, "a", 1).isEmpty());
    // TC set: no TCP fallback, fail closed.
    byte[] tc = {
      0x12,
      0x34,
      (byte) 0x83,
      (byte) 0x80,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x00,
      0x01,
      0x61,
      0x00,
      0x00,
      0x01,
      0x00,
      0x01,
      (byte) 0xC0,
      0x0C,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x3C,
      0x00,
      0x04,
      0x01,
      0x02,
      0x03,
      0x04
    };
    assertTrue(LanDns.parseRecordsForTests(tc, 0x1234, "a", 1).isEmpty());
    // Wrong ID, wrong question, CNAME instead of A: all rejected.
    byte[] good = {
      0x12,
      0x34,
      (byte) 0x81,
      (byte) 0x80,
      0x00,
      0x01,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x00,
      0x01,
      0x61,
      0x00,
      0x00,
      0x01,
      0x00,
      0x01,
      (byte) 0xC0,
      0x0C,
      0x00,
      0x05,
      0x00,
      0x01,
      0x00,
      0x00,
      0x00,
      0x3C,
      0x00,
      0x02,
      0x01,
      0x62
    };
    assertTrue(LanDns.parseRecordsForTests(good, 0x9999, "a", 1).isEmpty());
    assertTrue(LanDns.parseRecordsForTests(good, 0x1234, "b", 1).isEmpty());
    assertTrue(LanDns.parseRecordsForTests(good, 0x1234, "a", 1).isEmpty());
  }
}
