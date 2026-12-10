package com.deepseekharness.app.util;

import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict, bounded, UDP-only DNS client for confirming the device's own VPN
 * names: PTR the local address, then forward-A the returned name and accept
 * only when it resolves back to the very address we hold. No TCP fallback, no
 * CNAME chasing, no system resolver, no retries beyond the caller's server
 * list, and never on the request path — callers run this off the serving
 * threads with a fixed timeout.
 */
public final class LanDns {
  private LanDns() {}

  static final int QTYPE_A = 1;
  static final int QTYPE_PTR = 12;
  private static final int MAX_JUMPS = 64;
  private static final int MAX_ANSWERS = 8;

  /**
   * Binds a fresh datagram socket to a specific network (e.g. the active VPN)
   * before connecting it to the chosen DNS server. Null means unbound, which
   * only test doubles use; production always binds so answers provably come
   * through the VPN under test — a plain unbound socket authenticates nothing.
   */
  public interface DatagramBinder {
    void bind(DatagramSocket socket) throws java.io.IOException;
  }

  /**
   * Resolve self names for numeric IPv4 literals: PTR each address, then
   * forward-A every returned name and keep it only when the A record equals
   * the queried address. Returns ip -&gt; [fqdn, short?], possibly empty.
   */
  public static Map<String, List<String>> resolveAll(
      List<String> ips,
      List<InetSocketAddress> servers,
      List<String> suffixes,
      int timeoutMs,
      DatagramBinder binder) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    if (ips == null || servers == null || servers.isEmpty()) return out;
    for (String ip : ips) {
      if (ip == null
          || !LanAddressPolicy.usableIpv4(ip)
          || !LanTailscaleNames.inTailscaleRange(ip)) continue;
      out.put(ip, resolveOne(ip, servers, suffixes, Math.max(1, timeoutMs), binder));
    }
    return out;
  }

  private static List<String> resolveOne(
      String ip,
      List<InetSocketAddress> servers,
      List<String> suffixes,
      int timeoutMs,
      DatagramBinder binder) {
    List<String> names = new ArrayList<>();
    String[] octets = ip.split("\\.", -1);
    if (octets.length != 4) return names;
    String arpa =
        octets[3] + "." + octets[2] + "." + octets[1] + "." + octets[0] + ".in-addr.arpa";
    for (InetSocketAddress server : servers) {
      if (server == null) continue;
      int id = (int) (Math.random() * 65536);
      byte[] reply = query(arpa, QTYPE_PTR, server, timeoutMs, id, binder);
      if (reply == null) continue;
      List<byte[]> ptrs = parseAnswerRdata(reply, id, arpa, QTYPE_PTR);
      if (ptrs == null) continue;
      for (byte[] rdata : ptrs) {
        String fqdn = decodeName(rdata, 0);
        if (fqdn == null) continue;
        String normalized =
            com.deepseekharness.app.LanRequestOrigin.normalizeHostname(fqdn);
        if (normalized == null) continue;
        if (!forwardConfirms(normalized, ip, servers, timeoutMs, binder)) continue;
        if (!names.contains(normalized)) names.add(normalized);
        String shorter = LanTailscaleNames.shortFromFqdn(normalized, suffixes);
        if (shorter != null && !names.contains(shorter)) names.add(shorter);
        if (names.size() >= MAX_ANSWERS) break;
      }
      return names;
    }
    return names;
  }

  private static boolean forwardConfirms(
      String name,
      String ip,
      List<InetSocketAddress> servers,
      int timeoutMs,
      DatagramBinder binder) {
    for (InetSocketAddress server : servers) {
      if (server == null) continue;
      int id = (int) (Math.random() * 65536);
      byte[] reply = query(name, QTYPE_A, server, timeoutMs, id, binder);
      if (reply == null) continue;
      List<byte[]> records = parseAnswerRdata(reply, id, name, QTYPE_A);
      if (records == null) continue;
      for (byte[] rdata : records) {
        if (rdata.length == 4
            && (rdata[0] & 0xff) == Integer.parseInt(ip.split("\\.", -1)[0])
            && (rdata[1] & 0xff) == Integer.parseInt(ip.split("\\.", -1)[1])
            && (rdata[2] & 0xff) == Integer.parseInt(ip.split("\\.", -1)[2])
            && (rdata[3] & 0xff) == Integer.parseInt(ip.split("\\.", -1)[3])) return true;
      }
      return false;
    }
    return false;
  }

  private static byte[] query(
      String qname,
      int qtype,
      InetSocketAddress server,
      int timeoutMs,
      int id,
      DatagramBinder binder) {
    byte[] question = buildQuery(qname, qtype, id);
    if (question == null || server == null || server.getAddress() == null) return null;
    try (DatagramSocket socket = new DatagramSocket()) {
      // A bound socket proves the exchange went through the intended network
      // (e.g. the VPN); an unbound socket authenticates nothing and exists
      // only for host-side tests.
      if (binder != null) binder.bind(socket);
      socket.connect(server.getAddress(), server.getPort());
      socket.setSoTimeout(Math.max(1, timeoutMs));
      socket.send(new DatagramPacket(question, question.length));
      byte[] buffer = new byte[512];
      DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
      socket.receive(reply);
      byte[] message = new byte[reply.getLength()];
      System.arraycopy(reply.getData(), reply.getOffset(), message, 0, message.length);
      if (!validReplyHeader(message, id)) return null;
      return message;
    } catch (Exception failure) {
      return null;
    }
  }

  private static boolean validReplyHeader(byte[] message, int id) {
    if (message == null || message.length < 12) return false;
    int got = ((message[0] & 0xff) << 8) | (message[1] & 0xff);
    if (got != (id & 0xffff)) return false;
    int flags = ((message[2] & 0xff) << 8) | (message[3] & 0xff);
    // QR must be set, OPCODE zero, TC clear (no TCP fallback, ever).
    if ((flags & 0x8000) == 0 || (flags & 0x7800) != 0 || (flags & 0x0200) != 0) return false;
    int rcode = flags & 0x000f;
    // RCODE 0 (answer) and 3 (NXDOMAIN) terminate; anything else is retried
    // on the next server or dropped.
    if (rcode != 0 && rcode != 3) return false;
    int qdcount = ((message[4] & 0xff) << 8) | (message[5] & 0xff);
    return qdcount == 1;
  }

  /** Raw RDATA of answer RRs matching id/qname/qtype, or null on any structural fault. */
  static List<byte[]> parseAnswerRdata(byte[] message, int id, String qname, int qtype) {
    List<byte[]> out = new ArrayList<>();
    if (message == null || message.length < 12) return null;
    int got = ((message[0] & 0xff) << 8) | (message[1] & 0xff);
    if (got != (id & 0xffff) || qname == null) return null;
    int flags = ((message[2] & 0xff) << 8) | (message[3] & 0xff);
    if ((flags & 0x8000) == 0 || (flags & 0x7800) != 0 || (flags & 0x0200) != 0) return null;
    int rcode = flags & 0x000f;
    if (rcode == 3) return out;
    if (rcode != 0) return null;
    int qdcount = ((message[4] & 0xff) << 8) | (message[5] & 0xff);
    int ancount = ((message[6] & 0xff) << 8) | (message[7] & 0xff);
    if (qdcount != 1) return null;
    int pos = 12;
    // Question must echo ours, case-insensitively.
    Decoded question = decodeNameAt(message, pos);
    if (question == null || !question.text.equalsIgnoreCase(qname)) return null;
    pos = question.next;
    if (pos + 4 > message.length) return null;
    int qqtype = ((message[pos] & 0xff) << 8) | (message[pos + 1] & 0xff);
    int qqclass = ((message[pos + 2] & 0xff) << 8) | (message[pos + 3] & 0xff);
    if (qqtype != (qtype & 0xffff) || qqclass != 1) return null;
    pos += 4;
    for (int i = 0; i < ancount && out.size() < MAX_ANSWERS; i++) {
      Decoded name = decodeNameAt(message, pos);
      if (name == null) return null;
      pos = name.next;
      if (pos + 10 > message.length) return null;
      int type = ((message[pos] & 0xff) << 8) | (message[pos + 1] & 0xff);
      int clazz = ((message[pos + 2] & 0xff) << 8) | (message[pos + 3] & 0xff);
      int rdlength = ((message[pos + 8] & 0xff) << 8) | (message[pos + 9] & 0xff);
      pos += 10;
      if (rdlength < 0 || pos + rdlength > message.length) return null;
      if (clazz == 1 && type == (qtype & 0xffff) && name.text.equalsIgnoreCase(qname)) {
        byte[] rdata = new byte[rdlength];
        System.arraycopy(message, pos, rdata, 0, rdlength);
        if (qtype == QTYPE_A && rdlength != 4) return null;
        out.add(rdata);
      }
      pos += rdlength;
    }
    return out;
  }

  private static final class Decoded {
    final String text;
    final int next;

    Decoded(String text, int next) {
      this.text = text;
      this.next = next;
    }
  }

  /** Decode a possibly compressed domain name; null on any fault, no exceptions out. */
  static Decoded decodeNameAt(byte[] message, int offset) {
    if (message == null) return null;
    StringBuilder out = new StringBuilder();
    int pos = offset;
    int jumps = 0;
    boolean jumped = false;
    int next = -1;
    while (true) {
      if (pos < 0 || pos >= message.length || jumps > MAX_JUMPS) return null;
      int length = message[pos] & 0xff;
      if ((length & 0xc0) == 0xc0) {
        if (pos + 1 >= message.length) return null;
        if (!jumped) next = pos + 2;
        pos = ((length & 0x3f) << 8) | (message[pos + 1] & 0xff);
        jumped = true;
        jumps++;
        continue;
      }
      if (length == 0) {
        pos++;
        if (!jumped) next = pos;
        break;
      }
      if (length > 63 || pos + 1 + length > message.length) return null;
      if (out.length() > 0) out.append('.');
      for (int i = 1; i <= length; i++) {
        char c = (char) (message[pos + i] & 0xff);
        if (c > 127) return null;
        out.append(c);
      }
      if (out.length() > 253) return null;
      pos += 1 + length;
    }
    if (out.length() == 0) return null;
    return new Decoded(out.toString(), next);
  }

  static String decodeName(byte[] rdata, int offset) {
    Decoded decoded = decodeNameAt(rdata, offset);
    return decoded == null ? null : decoded.text;
  }

  /** Encode one question; null when the name is not a strict numeric or hostname literal. */
  static byte[] buildQuery(String qname, int qtype, int id) {
    if (qname == null || qname.isEmpty() || qname.length() > 253) return null;
    String[] labels = qname.split("\\.", -1);
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    for (String label : labels) {
      if (label.isEmpty() || label.length() > 63) return null;
      for (int i = 0; i < label.length(); i++) {
        char c = label.charAt(i);
        if (c > 127) return null;
      }
      body.write(label.length());
      for (int i = 0; i < label.length(); i++) body.write(label.charAt(i));
    }
    body.write(0);
    byte[] question = body.toByteArray();
    byte[] message = new byte[12 + question.length + 4];
    message[0] = (byte) (id >> 8);
    message[1] = (byte) id;
    message[2] = 0x01;
    message[3] = 0x00;
    message[4] = 0;
    message[5] = 1;
    System.arraycopy(question, 0, message, 12, question.length);
    int tail = 12 + question.length;
    message[tail] = (byte) (qtype >> 8);
    message[tail + 1] = (byte) qtype;
    message[tail + 2] = 0;
    message[tail + 3] = 1;
    return message;
  }

  // Test-only shims with stable names (same package).
  static String readQnameForTests(byte[] request) {
    if (request == null || request.length < 12) return null;
    Decoded decoded = decodeNameAt(request, 12);
    return decoded == null ? null : decoded.text;
  }

  static List<byte[]> parseRecordsForTests(byte[] message, int id, String qname, int qtype) {
    List<byte[]> out = parseAnswerRdata(message, id, qname, qtype);
    return out == null ? java.util.Collections.emptyList() : out;
  }

  static byte[] buildResponseForTests(
      int id, String qname, int qtype, String[] names, byte[][] addresses) {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] question = buildQuery(qname, qtype, id);
      if (question == null) return null;
      // Rebuild header as a response with one answer section count.
      int answers = names.length + addresses.length;
      byte[] header = new byte[12];
      header[0] = (byte) (id >> 8);
      header[1] = (byte) id;
      header[2] = (byte) 0x81;
      header[3] = (byte) 0x80;
      header[5] = 1;
      header[7] = (byte) answers;
      out.write(header, 0, 12);
      byte[] qsection = new byte[question.length - 12];
      System.arraycopy(question, 12, qsection, 0, qsection.length);
      out.write(qsection, 0, qsection.length);
      byte[] pointer = {(byte) 0xC0, 0x0C};
      for (String name : names) {
        byte[] encoded = encodeName(name);
        if (encoded == null) return null;
        out.write(pointer, 0, 2);
        out.write((qtype >> 8) & 0xff);
        out.write(qtype & 0xff);
        out.write(0);
        out.write(1);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(60);
        out.write((encoded.length >> 8) & 0xff);
        out.write(encoded.length & 0xff);
        out.write(encoded, 0, encoded.length);
      }
      for (byte[] address : addresses) {
        out.write(pointer, 0, 2);
        out.write((qtype >> 8) & 0xff);
        out.write(qtype & 0xff);
        out.write(0);
        out.write(1);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(60);
        out.write((address.length >> 8) & 0xff);
        out.write(address.length & 0xff);
        out.write(address, 0, address.length);
      }
      return out.toByteArray();
    } catch (Exception impossible) {
      return null;
    }
  }

  private static byte[] encodeName(String name) {
    if (name == null || name.isEmpty()) return null;
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (String label : name.split("\\.", -1)) {
      if (label.isEmpty() || label.length() > 63) return null;
      out.write(label.length());
      for (int i = 0; i < label.length(); i++) {
        char c = label.charAt(i);
        if (c > 127) return null;
        out.write(c);
      }
    }
    out.write(0);
    return out.toByteArray();
  }
}
