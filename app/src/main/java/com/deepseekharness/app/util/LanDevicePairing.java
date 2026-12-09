package com.deepseekharness.app.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persistent per-device LAN pairing, Android-free so it stays unit-testable.
 *
 * <p>A pairing is created only from an explicit password bootstrap while the
 * host opt-in ({@code lan_remember_devices}) is on. Each device gets its own
 * random secret; only a salted SHA-256 hash is persisted, never the secret,
 * and verification is constant-time. Pairings expire, are capped, are never
 * part of backup exports, die with a password change, and never reuse the
 * dsh backend token: the presented credential is worthless without this
 * store, and this store is worthless without the live run's session token.
 */
public final class LanDevicePairing {
  /**
   * Pairing lifetime: 90 days from creation, across dsh restarts. Only the
   * session cookies minted from a pairing are bound to a generation; the
   * pairing record itself survives them until expiry or revocation.
   */
  public static final long PAIRING_TTL_MS = 90L * 24 * 3600 * 1000;

  /** Pair-cookie Max-Age matching the pairing lifetime (90 days in seconds). */
  public static final String PAIR_COOKIE_MAX_AGE = "7776000";

  /** Maximum remembered devices; the oldest-created is evicted first. */
  public static final int MAX_DEVICES = 16;

  private LanDevicePairing() {}

  /** One remembered device. All fields are plain text except the secret hash. */
  public static final class Device {
    public final String id;
    public final String saltB64;
    public final String hashB64;
    public final long createdAt;
    public final long expiresAt;

    public Device(String id, String saltB64, String hashB64, long createdAt, long expiresAt) {
      this.id = id;
      this.saltB64 = saltB64;
      this.hashB64 = hashB64;
      this.createdAt = createdAt;
      this.expiresAt = expiresAt;
    }
  }

  /** Freshly created pairing: the presented credential plus the stored record. */
  public static final class Created {
    /** Presented to the device once, as the {@code dsha_pair} cookie value. */
    public final String presented;

    public final Device device;

    Created(String presented, Device device) {
      this.presented = presented;
      this.device = device;
    }
  }

  /**
   * Create a pairing: random device id (16 bytes) and secret (32 bytes). The
   * returned {@link Created#presented} value ({@code id.secret}) is the only
   * copy of the secret; only salt+hash reach the store.
   */
  public static Created create(SecureRandom random, long nowMs) {
    byte[] id = new byte[16];
    byte[] secret = new byte[32];
    byte[] salt = new byte[16];
    random.nextBytes(id);
    random.nextBytes(secret);
    random.nextBytes(salt);
    String idText = base64(id);
    String secretText = base64(secret);
    String saltText = base64(salt);
    return new Created(
        idText + "." + secretText,
        new Device(
            idText,
            saltText,
            base64(sha256(saltText + "." + secretText)),
            nowMs,
            nowMs + PAIRING_TTL_MS));
  }

  /**
   * Verify a presented {@code id.secret} credential against the store at
   * {@code nowMs}. Unknown ids, malformed values and expired records fail
   * closed; hash comparison is constant-time.
   */
  public static boolean verify(Map<String, Device> store, String presented, long nowMs) {
    if (store == null || presented == null) return false;
    int dot = presented.indexOf('.');
    if (dot <= 0 || dot != presented.lastIndexOf('.')) return false;
    String id = presented.substring(0, dot);
    String secret = presented.substring(dot + 1);
    if (id.isEmpty() || secret.isEmpty()) return false;
    Device device = store.get(id);
    if (device == null
        || !id.equals(device.id)
        || device.expiresAt <= nowMs
        || device.createdAt > nowMs) return false;
    byte[] expected;
    byte[] actual;
    try {
      expected = Base64.getUrlDecoder().decode(device.hashB64);
      actual = sha256(device.saltB64 + "." + secret);
    } catch (IllegalArgumentException malformed) {
      return false;
    }
    return MessageDigest.isEqual(expected, actual);
  }

  /** Drop expired records and evict oldest-created beyond {@link #MAX_DEVICES}. */
  public static Map<String, Device> prune(Map<String, Device> store, long nowMs) {
    Map<String, Device> kept = new LinkedHashMap<>();
    if (store == null) return kept;
    for (Map.Entry<String, Device> entry : store.entrySet()) {
      Device device = entry.getValue();
      if (device == null || !entry.getKey().equals(device.id) || device.expiresAt <= nowMs)
        continue;
      kept.put(entry.getKey(), device);
    }
    while (kept.size() > MAX_DEVICES) {
      String oldest = null;
      long oldestAt = Long.MAX_VALUE;
      for (Map.Entry<String, Device> entry : kept.entrySet()) {
        if (entry.getValue().createdAt < oldestAt) {
          oldestAt = entry.getValue().createdAt;
          oldest = entry.getKey();
        }
      }
      if (oldest == null) break;
      kept.remove(oldest);
    }
    return kept;
  }

  /** Serialize for private local storage (never backup). Malformed lines are skipped on read. */
  public static String serialize(Map<String, Device> store) {
    StringBuilder out = new StringBuilder();
    if (store == null) return "";
    for (Device device : store.values()) {
      if (device == null || device.id == null || device.saltB64 == null || device.hashB64 == null)
        continue;
      if (out.length() > 0) out.append('\n');
      out.append(device.id)
          .append(':')
          .append(device.saltB64)
          .append(':')
          .append(device.hashB64)
          .append(':')
          .append(device.createdAt)
          .append(':')
          .append(device.expiresAt);
    }
    return out.toString();
  }

  /** Parse {@link #serialize} output; malformed lines never fail the whole store. */
  public static Map<String, Device> parse(String raw) {
    Map<String, Device> store = new LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) return store;
    for (String line : raw.split("\n")) {
      String[] parts = line.split(":", -1);
      if (parts.length != 5) continue;
      try {
        long created = Long.parseLong(parts[3]);
        long expires = Long.parseLong(parts[4]);
        if (parts[0].isEmpty()
            || parts[1].isEmpty()
            || parts[2].isEmpty()
            || created < 0
            || expires <= created) continue;
        // Stored hashes must decode; a corrupted line cannot become a device.
        Base64.getUrlDecoder().decode(parts[1]);
        Base64.getUrlDecoder().decode(parts[2]);
        store.put(parts[0], new Device(parts[0], parts[1], parts[2], created, expires));
      } catch (IllegalArgumentException | ArithmeticException invalid) {
        // Skip one bad line, keep the rest of the store.
      }
    }
    return store;
  }

  private static String base64(byte[] raw) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
  }

  private static byte[] sha256(String text) {
    try {
      return MessageDigest.getInstance("SHA-256")
          .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
