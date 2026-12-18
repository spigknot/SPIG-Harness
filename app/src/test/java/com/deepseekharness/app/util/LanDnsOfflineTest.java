package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Test;

/** 用虚构名称和内存报文覆盖 VPN 权威应答；无系统解析、端口或网络依赖。 */
public final class LanDnsOfflineTest {
  private static final int ID = 0x6742;
  private static final String PTR = "9.0.64.100.in-addr.arpa";
  private static final String SHORT = "lab-ace-2-pro";
  private static final String SUFFIX = "tail123456.ts.net";
  private static final String FQDN = SHORT + "." + SUFFIX;
  private static final byte[] IP = {100, 64, 0, 9};

  private static byte[] name(String value) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    for (String label : value.split("\\.")) {
      bytes.write(label.length());
      bytes.write(label.getBytes(StandardCharsets.US_ASCII));
    }
    bytes.write(0);
    return bytes.toByteArray();
  }

  // 响应的所有者名不压缩，问题与回答各一条，不复用生产端的报文生成器。
  private static byte[] answer(String owner, int type, byte[] data) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(bytes);
    for (int word : new int[] {ID, 0x8580, 1, 1, 0, 0}) out.writeShort(word);
    for (int i = 0; i < 2; i++) {
      out.write(name(owner));
      out.writeShort(type);
      out.writeShort(1);
    }
    out.writeInt(60);
    out.writeShort(data.length);
    out.write(data);
    return bytes.toByteArray();
  }

  @After
  public void clearCache() {
    LanTailnetSuggester.resetForTests();
  }

  @Test
  public void authoritativePtrAndForwardAUseExactVpnSuffix() throws IOException {
    byte[] ptr = answer(PTR, 12, name(FQDN));
    List<byte[]> records = LanDns.parseRecordsForTests(ptr, ID, PTR, 12);
    assertEquals(1, records.size());
    String fqdn = LanDns.decodeName(records.get(0), 0);
    assertEquals(FQDN, fqdn);
    byte[] forward = answer(FQDN, 1, IP);
    List<byte[]> addresses = LanDns.parseRecordsForTests(forward, ID, fqdn, 1);
    assertEquals(1, addresses.size());
    assertArrayEquals(IP, addresses.get(0));
    assertEquals(SHORT, LanTailscaleNames.shortFromFqdn(fqdn, List.of(SUFFIX)));
    assertNull(LanTailscaleNames.shortFromFqdn(fqdn, List.of("ts.net")));
    assertNull(LanTailscaleNames.shortFromFqdn(fqdn, List.of("other.ts.net")));
  }

  @Test
  public void unrelatedOrIncompleteAnswersDoNotProduceRecords() throws IOException {
    byte[] ptr = answer(PTR, 12, name(FQDN));
    assertTrue(LanDns.parseRecordsForTests(ptr, ID + 1, PTR, 12).isEmpty());
    assertTrue(LanDns.parseRecordsForTests(ptr, ID, "8.0.64.100.in-addr.arpa", 12).isEmpty());
    assertTrue(LanDns.parseRecordsForTests(ptr, ID, PTR, 1).isEmpty());
    for (int end = 0; end < ptr.length; end++) {
      assertTrue(LanDns.parseRecordsForTests(Arrays.copyOf(ptr, end), ID, PTR, 12).isEmpty());
    }
  }

  @Test
  public void bothCachedSuggestionsStayPendingUntilSavedAndExpireTogether() {
    Object network = new Object();
    List<String> pair = List.of(FQDN, SHORT);
    String ip = "100.64.0.9";
    long now = 10_000L;
    assertTrue(LanTailnetSuggester.adopt("tun0", ip, pair, now, List.of(ip), network));
    long expiry = now + LanTailnetSuggester.TTL_MS;
    List<String> shown = LanTailnetSuggester.peek("tun0", ip, network, expiry - 1);
    assertEquals(pair, shown);
    for (String candidate : shown) {
      assertEquals(
          LanTailscaleNames.NameState.PENDING,
          LanTailscaleNames.classify(candidate, List.of("manual"), shown, true));
    }
    assertTrue(LanTailnetSuggester.peek("tun0", ip, network, expiry).isEmpty());
    assertTrue(LanTailnetSuggester.peek("wlan0", ip, network, now).isEmpty());
  }
}
