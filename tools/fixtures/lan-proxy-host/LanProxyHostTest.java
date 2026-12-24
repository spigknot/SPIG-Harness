package com.deepseekharness.app;

import static org.junit.Assert.*;

import com.deepseekharness.app.util.HttpProtocol;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.After;
import org.junit.Test;

/** Host sockets execute the actual proxy. All credentials are generated fixture values. */
@org.junit.Ignore("LAN_UNSAFE_HOST_BIND: fixed ports and production LAN discovery")
public class LanProxyHostTest {
  static final String COOKIE = "dsh-auth-fixture=v1.host.signature";
  static final String PASSWORD = "fixture密码123";
  static final String VERIFIER = com.deepseekharness.app.util.LanPassword.create(PASSWORD);
  static android.content.Context context() { return new android.content.Context(VERIFIER); }

  static final class Backend implements AutoCloseable {
    final ServerSocket server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
    final String label;
    final BlockingQueue<HttpProtocol.Head> requests = new LinkedBlockingQueue<>();
    final java.util.concurrent.CountDownLatch stallOpen = new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicInteger stallArrivals = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger slowArrivals = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger endlessArrivals = new java.util.concurrent.atomic.AtomicInteger();
    volatile long stallHoldMs = 10_000;
    final ExecutorService workers = Executors.newCachedThreadPool(r -> {
      Thread thread = new Thread(r, "lan-fixture-backend");
      thread.setDaemon(true);
      return thread;
    });

    Backend(String label) throws IOException {
      this.label = label;
      workers.execute(() -> {
        while (!server.isClosed()) {
          try {
            Socket socket = server.accept();
            workers.execute(() -> serve(socket));
          } catch (IOException closed) { break; }
        }
      });
    }

    void serve(Socket socket) {
      try (socket) {
        HttpProtocol.Head request = HttpProtocol.readHead(socket.getInputStream(), socket,
            HttpProtocol.LAN, HttpProtocol.deadline(3000), true);
        if (request == null) return;
        requests.add(request);
        assertEquals(COOKIE, request.value("Cookie"));
        if (request.target.startsWith("/stall")) {
          // Bounded long-lived EventSource: holds its stream lane until the
          // test releases it, then closes normally. Ordinary shape, no flood.
          stallArrivals.incrementAndGet();
          socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n: open\n\n").getBytes(StandardCharsets.US_ASCII));
          socket.getOutputStream().flush();
          try {
            stallOpen.await(stallHoldMs, TimeUnit.MILLISECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          try {
            socket.getOutputStream().write((": done:" + label).getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
          } catch (IOException clientGone) {
            // A client that closed mid-silence is routine, not an error.
          }
          return;
        }
        if (request.target.equals("/upgrade")) {
          String accept = Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-1").digest(
              (request.value("Sec-WebSocket-Key") + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
          socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
          socket.getOutputStream().flush();
          byte[] frame = socket.getInputStream().readNBytes(3);
          socket.getOutputStream().write(frame);
          socket.getOutputStream().flush();
          socket.getInputStream().read();
          return;
        }
        if (request.target.equals("/invalid-upgrade")) {
          socket.getOutputStream().write("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: invalid\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
          return;
        }
        if (request.target.startsWith("/endless")) {
          endlessArrivals.incrementAndGet();
          try {
            socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] chunk = "1\r\nx\r\n".getBytes(StandardCharsets.US_ASCII);
            while (true) {
              try {
                Thread.sleep(50);
              } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
              }
              socket.getOutputStream().write(chunk);
              socket.getOutputStream().flush();
            }
          } catch (IOException done) {
          }
          return;
        }
        if (request.target.startsWith("/slow")) {
          // Fixed small response after a latch: holds a SHORT worker without
          // touching the stream pool.
          slowArrivals.incrementAndGet();
          try {
            stallOpen.await(stallHoldMs, TimeUnit.MILLISECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
          }
          try {
            socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nslow").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
          } catch (IOException clientGone) {
          }
          return;
        }
        if (request.target.equals("/api/directoryPicker/list")) {
          // Listing shape: small fixed JSON request and response, always the
          // short lane. Synthetic constant body; never real paths or content.
          socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 12\r\nConnection: close\r\n\r\n{\"items\":[]}").getBytes(StandardCharsets.US_ASCII));
          return;
        }
        if (request.target.equals("/chunked")) {
          socket.getOutputStream().write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTrailer: X-Fixture\r\nConnection: close\r\n\r\n3\r\nabc\r\n0\r\nX-Fixture: kept\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
          return;
        }
        int status = request.target.equals("/forbidden") ? 403 : request.target.equals("/unauthorized") ? 401 : 200;
        byte[] body = label.getBytes(StandardCharsets.US_ASCII);
        socket.getOutputStream().write(("HTTP/1.1 " + status + " Fixture\r\nContent-Length: "
            + body.length + "\r\nSet-Cookie: dsh-auth-fixture=backend-secret; HttpOnly\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().write(body);
      } catch (IOException ignored) { }
      catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    public void close() throws IOException {
      server.close();
      workers.shutdownNow();
    }
  }

  @After public void stop() { LanProxyService.stop(); }

  @Test public void readingConnectionCredentialRequiresTheCurrentBoundGenerationAndCannotReviveIt()
      throws Exception {
    LanProxyService.stop();
    assertEquals("", LanProxyService.boundLanToken(29));
    try (Backend backend = new Backend("credential-read")) {
      start(backend, 29);
      String current = LanProxyService.boundLanToken(29);
      assertFalse(current.isEmpty());
      assertEquals("", LanProxyService.boundLanToken(28));
      LanProxyService.stopLanListener();
      assertEquals("", LanProxyService.boundLanToken(29));
      assertEquals("", LanProxyService.boundLanToken(29));
      assertFalse(LanProxyService.isBound());
      assertTrue("disabling LAN retains local backend authentication", LanProxyService.hasDshAuth(29));
    }
  }

  /**
   * DI-provided test address: resolved from the listener's own bound addresses
   * (or {@code -Ddsha.test.lan.host} when the environment needs an explicit
   * one). Never assumed to be loopback: production reserves 127.0.0.1:3080
   * exclusively for the local backend, so the fixture must not weaken
   * production to reach it.
   */
  static String CONNECT_HOST = null;

  static void start(Backend backend, long generation) throws Exception {
    assertTrue(LanProxyService.setDshAuthCookie(COOKIE, generation));
    LanProxyService.start(null, context(), backend.server.getLocalPort(), generation);
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
    assertTrue("fixture LAN listener did not bind", LanProxyService.isBound());
    String override = System.getProperty("dsha.test.lan.host");
    java.util.List<String> bound = LanProxyService.boundAddresses(generation);
    CONNECT_HOST =
        override != null && !override.isEmpty()
            ? override
            : (bound.isEmpty() ? null : bound.get(0));
    assertNotNull("no bound LAN address provides the DI test IP", CONNECT_HOST);
  }

  static byte[] request(String target, String token, boolean queryCredential) throws Exception {
    return requestAt(LanProxyService.port(), target, token, queryCredential);
  }

  static byte[] requestAt(int port, String target, String token, boolean queryCredential) throws Exception {
    try (Socket socket = new Socket(CONNECT_HOST, port)) {
      socket.setSoTimeout(4000);
      String header = "GET " + target + " HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + port + "\r\nConnection: close\r\n"
          + (queryCredential ? "" : "Cookie: dsha_lan=" + token + "\r\n") + "\r\n";
      socket.getOutputStream().write(header.getBytes(StandardCharsets.US_ASCII));
      return socket.getInputStream().readAllBytes();
    }
  }

  static String response(String target, String token) throws Exception {
    return new String(request(target, token, false), StandardCharsets.UTF_8);
  }

  static String basic(String password) {
    return "Basic " + Base64.getEncoder().encodeToString(("dsha:" + password).getBytes(StandardCharsets.UTF_8));
  }

  static String raw(String method, String target, String headers) throws Exception {
    return rawHost(method, target, CONNECT_HOST + ":" + LanProxyService.port(), headers);
  }

  static String rawHost(String method, String target, String host, String headers) throws Exception {
    int port = LanProxyService.port();
    try (Socket socket = new Socket(CONNECT_HOST, port)) {
      socket.setSoTimeout(5000);
      socket.getOutputStream().write((method + " " + target + " HTTP/1.1\r\nHost: " + host
          + "\r\nConnection: close\r\n" + headers + "\r\n").getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  static String login(String password) throws Exception {
    return raw("GET", "/", "Authorization: " + basic(password) + "\r\n");
  }

  static String rawPost(String target, String body) throws Exception {
    // Small fixed bodies only: the listing shape never streams its request.
    try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
      socket.setSoTimeout(5000);
      socket.getOutputStream().write(("POST " + target + " HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
          + LanProxyService.port() + "\r\nContent-Type: application/json\r\nContent-Length: "
          + body.length() + "\r\nConnection: close\r\n\r\n" + body)
          .getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  static String cookieFrom(String reply) {
    for (String line : reply.split("\r\n"))
      if (line.startsWith("Set-Cookie: dsha_lan=")) return line.substring("Set-Cookie: ".length()).split(";", 2)[0];
    throw new AssertionError("missing LAN session cookie: " + reply);
  }

  @Test public void passwordLoginAndSessionKeepCredentialsOutOfBackend() throws Exception {
    try (Backend backend = new Backend("authenticated")) {
      start(backend, 30);
      String denied = raw("GET", "/", "");
      assertTrue(denied.startsWith("HTTP/1.1 401"));
      assertTrue(denied.contains("WWW-Authenticate: Basic"));
      String reply = login(PASSWORD);
      assertTrue(reply.startsWith("HTTP/1.1 303"));
      assertTrue(reply.contains("HttpOnly; SameSite=Strict"));
      assertFalse(reply.contains(PASSWORD));
      assertFalse(reply.contains("Location: /?token="));
      String session = cookieFrom(reply);
      String forwarded = raw("GET", "/", "Cookie: " + session + "; external=private\r\nAuthorization: " + basic(PASSWORD) + "\r\n");
      assertTrue(forwarded.endsWith("authenticated"));
      HttpProtocol.Head request = backend.requests.poll(2, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals(COOKIE, request.value("Cookie"));
      assertTrue(request.value("Authorization").isEmpty());
      assertFalse(forwarded.contains(COOKIE));
      assertTrue(login("wrong-password").startsWith("HTTP/1.1 401"));
      assertTrue(raw("POST", "/", "Authorization: " + basic(PASSWORD) + "\r\nContent-Length: 0\r\n").startsWith("HTTP/1.1 401"));
    }
  }

  @Test public void passwordAndSessionAreRevokedWhenListenerRestarts() throws Exception {
    try (Backend backend = new Backend("rotated")) {
      start(backend, 31);
      String oldCookie = cookieFrom(login(PASSWORD));
      LanProxyService.stopLanListener();
      String replacement = "replacement密码456";
      LanProxyService.start(null, new android.content.Context(com.deepseekharness.app.util.LanPassword.create(replacement)), backend.server.getLocalPort(), 31);
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
      while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
      assertTrue(LanProxyService.isBound());
      assertTrue(raw("GET", "/", "Cookie: " + oldCookie + "\r\n").startsWith("HTTP/1.1 401"));
      assertTrue(login(PASSWORD).startsWith("HTTP/1.1 401"));
      assertTrue(login(replacement).startsWith("HTTP/1.1 303"));
    }
  }

  @Test public void crossOriginCannotUseAnAuthenticatedSession() throws Exception {
    try (Backend backend = new Backend("cross-origin")) {
      start(backend, 32);
      String session = cookieFrom(login(PASSWORD));
      String reply = raw("GET", "/", "Cookie: " + session + "\r\nOrigin: http://attacker.example\r\nSec-Fetch-Site: cross-site\r\n");
      assertFalse("cross-origin request must not reach backend", reply.startsWith("HTTP/1.1 200"));
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
    }
  }

  @Test public void sameOriginSessionRequestsRemainUsable() throws Exception {
    try (Backend backend = new Backend("same-origin")) {
      start(backend, 33);
      String session = cookieFrom(login(PASSWORD));
      String origin = "http://" + CONNECT_HOST + ":" + LanProxyService.port();
      String reply = raw("GET", "/", "Cookie: " + session + "\r\nOrigin: " + origin + "\r\nSec-Fetch-Site: same-origin\r\n");
      assertTrue(reply.endsWith("same-origin"));
      assertNotNull(backend.requests.poll(2, TimeUnit.SECONDS));
      assertFalse(reply.contains("backend-secret"));
      assertFalse(reply.contains("dsh-auth-fixture"));
    }
  }

  @Test public void crossOriginWebsocketCannotUseAnAuthenticatedSession() throws Exception {
    try (Backend backend = new Backend("cross-origin-ws")) {
      start(backend, 34);
      String session = cookieFrom(login(PASSWORD));
      try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
        socket.setSoTimeout(5000);
        String headers = "GET /upgrade HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + LanProxyService.port()
            + "\r\nCookie: " + session + "\r\nOrigin: http://attacker.example\r\n"
            + "Sec-Fetch-Site: cross-site\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
            + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n";
        socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
        HttpProtocol.Head head = HttpProtocol.readHead(socket.getInputStream(), socket, HttpProtocol.LAN, HttpProtocol.deadline(5000), false);
        assertNotEquals("cross-origin websocket must not upgrade", 101, head.status);
      }
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
    }
  }

  @Test public void rebindingAndDuplicateHostCannotUseSession() throws Exception {
    try (Backend backend = new Backend("rebind")) {
      start(backend, 35);
      String session = cookieFrom(login(PASSWORD));
      String remote = "attacker.example:" + LanProxyService.port();
      assertTrue(rawHost("GET", "/", remote, "Cookie: " + session + "\r\nOrigin: http://" + remote + "\r\nSec-Fetch-Site: same-origin\r\n").startsWith("HTTP/1.1 403"));
      assertFalse(raw("GET", "/", "Host: " + remote + "\r\nCookie: " + session + "\r\n").startsWith("HTTP/1.1 200"));
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
    }
  }

  @Test public void multipleBrowserLoginsAndCookiesWorkWithoutFalseThrottling() throws Exception {
    try (Backend backend = new Backend("many-browsers")) {
      start(backend, 36);
      List<String> cookies = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        String login = login(PASSWORD);
        assertTrue("successful logins from same peer must not exhaust the failure limit", login.startsWith("HTTP/1.1 303"));
        cookies.add(cookieFrom(login));
      }
      for (String cookie : cookies) {
        String result = raw("GET", "/", "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\n");
        assertTrue(result.endsWith("many-browsers"));
      }
    }
  }

  @Test public void rateLimitReturns429AndRecoversAfterWindow() throws Exception {
    try (Backend backend = new Backend("rate-limit")) {
      start(backend, 37);
      // Keep real TCP and production throttle, while advancing its injectable clock
      // to exercise the one-minute recovery without making the suite sleep a minute.
      java.lang.reflect.Field runField = LanProxyService.class.getDeclaredField("activeRun");
      runField.setAccessible(true);
      Object run = runField.get(null);
      java.lang.reflect.Field throttleField = run.getClass().getDeclaredField("loginThrottle");
      throttleField.setAccessible(true);
      Object throttle = throttleField.get(run);
      java.lang.reflect.Field clockField = throttle.getClass().getDeclaredField("clock");
      clockField.setAccessible(true);
      java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1);
      clockField.set(throttle, (java.util.function.LongSupplier) now::get);
      for (int i = 0; i < 6; i++) assertTrue(login("wrong-password").startsWith("HTTP/1.1 401"));
      String limited = login(PASSWORD);
      assertTrue(limited.startsWith("HTTP/1.1 429"));
      assertTrue(limited.contains("Retry-After: 60"));
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
      now.addAndGet(TimeUnit.SECONDS.toNanos(60));
      assertTrue(login(PASSWORD).startsWith("HTTP/1.1 303"));
    }
  }

  @Test public void routeDenialsDoNotPermanentlyPoisonOtherRequests() throws Exception {
    try (Backend backend = new Backend("route-denial")) {
      start(backend, 11);
      String token = LanProxyService.getLanToken(null);
      assertTrue(response("/forbidden", token).startsWith("HTTP/1.1 403"));
      assertTrue("route 403 must not destroy the current run's credential", response("/", token).startsWith("HTTP/1.1 200"));
      assertTrue(response("/unauthorized", token).startsWith("HTTP/1.1 401"));
      assertTrue("route 401 must not destroy the current run's credential", response("/", token).startsWith("HTTP/1.1 200"));
    }
  }

  @Test public void restartingListenerUsesTheNewActualBackendPort() throws Exception {
    try (Backend first = new Backend("first-port"); Backend second = new Backend("second-port")) {
      start(first, 12);
      String token = LanProxyService.getLanToken(null);
      assertTrue(response("/", token).endsWith("first-port"));
      start(second, 12);
      assertTrue("listener must capture the newly authenticated actual port", response("/", token).endsWith("second-port"));
    }
  }

  @Test public void unknownActualPortDoesNotFallBackToAnUnrelatedService() throws Exception {
    assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 13));
    LanProxyService.start(null, null, 0, 13);
    Thread.sleep(80);
    assertFalse("an unknown actual port cannot silently become 3080", LanProxyService.isBound());
  }

  @Test public void legacyQueryTokenIsRejected() throws Exception {
    try (Backend backend = new Backend("callback")) {
      start(backend, 14);
      String token = LanProxyService.getLanToken(null);
      String reply = new String(request("/auth/callback?code=fixture&token=" + token + "&state=fixture", token, true), StandardCharsets.UTF_8);
      assertTrue(reply.startsWith("HTTP/1.1 401"));
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
    }
  }

  @Test public void eightIdleKeepAlivePeersLeaveShortRequestsResponsive() throws Exception {
    List<Socket> idle = new ArrayList<>();
    try (Backend backend = new Backend("idle-peers")) {
      start(backend, 15);
      String token = LanProxyService.getLanToken(null);
      for (int i = 0; i < 8; i++) {
        Socket socket = new Socket(CONNECT_HOST, LanProxyService.port());
        idle.add(socket);
        socket.setSoTimeout(2500);
        String header = "GET / HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + LanProxyService.port() + "\r\nCookie: dsha_lan=" + token + "\r\n\r\n";
        socket.getOutputStream().write(header.getBytes(StandardCharsets.US_ASCII));
        var input = socket.getInputStream();
        var head = HttpProtocol.readHead(input, socket, HttpProtocol.LAN, HttpProtocol.deadline(2500), false);
        assertEquals(200, head.status);
        HttpProtocol.copyBody(head.responseBody(HttpProtocol.parse(header, true)), input, new ByteArrayOutputStream());
      }
      try (Socket current = new Socket(CONNECT_HOST, LanProxyService.port())) {
        current.setSoTimeout(2000);
        current.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + LanProxyService.port() + "\r\nCookie: dsha_lan=" + token + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        assertTrue("idle keep-alive sockets must not exhaust request workers", new String(current.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).startsWith("HTTP/1.1 200"));
      }
    } finally { for (Socket socket : idle) socket.close(); }
  }

  @Test public void chunkedBodyAndTrailerKeepTheirExactBoundary() throws Exception {
    try (Backend backend = new Backend("chunked")) {
      start(backend, 16);
      String reply = response("/chunked", LanProxyService.getLanToken(null));
      assertTrue(reply.startsWith("HTTP/1.1 200"));
      assertTrue(reply.contains("Transfer-Encoding: chunked\r\n"));
      assertTrue(reply.endsWith("\r\n\r\n3\r\nabc\r\n0\r\nX-Fixture: kept\r\n\r\n"));
    }
  }

  @Test public void onlyValidWebsocketHandshakeUpgradesAndStopClosesTheTunnel() throws Exception {
    try (Backend backend = new Backend("websocket")) {
      start(backend, 17);
      String token = LanProxyService.getLanToken(null);
      String credential = " HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + LanProxyService.port() + "\r\nOrigin: http://" + CONNECT_HOST + ":" + LanProxyService.port() + "\r\nCookie: dsha_lan=" + token
          + "\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n";
      try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
        socket.setSoTimeout(3000);
        socket.getOutputStream().write(("GET /invalid-upgrade" + credential).getBytes(StandardCharsets.US_ASCII));
        assertTrue(new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).startsWith("HTTP/1.1 502"));
      }
      try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
        socket.setSoTimeout(3000);
        socket.getOutputStream().write(("GET /upgrade" + credential).getBytes(StandardCharsets.US_ASCII));
        var head = HttpProtocol.readHead(socket.getInputStream(), socket, HttpProtocol.LAN, HttpProtocol.deadline(3000), false);
        assertEquals(101, head.status);
        byte[] frame = {(byte) 0x82, 1, 0x42};
        socket.getOutputStream().write(frame);
        assertArrayEquals(frame, socket.getInputStream().readNBytes(3));
        LanProxyService.stop(17);
        assertEquals(-1, socket.getInputStream().read());
        assertFalse(LanProxyService.hasDshAuth(17));
        assertFalse(LanProxyService.isBound());
      }
    }
  }

  @Test public void oldGenerationCannotStopOrAuthorizeTheNewGeneration() throws Exception {
    try (Backend backend = new Backend("generation")) {
      start(backend, 18);
      assertTrue(LanProxyService.port(18) > 0);
      assertEquals(0, LanProxyService.port(17));
      String old = LanProxyService.getLanToken(null);
      var snapshot = LanProxyService.snapshotDshAuth(18);
      assertTrue(LanProxyService.isCurrentDshAuth(snapshot));
      LanProxyService.stop(18);
      assertEquals(0, LanProxyService.port(18));
      start(backend, 19);
      assertEquals(0, LanProxyService.port(18));
      assertTrue(LanProxyService.port(19) > 0);
      assertFalse(LanProxyService.isCurrentDshAuth(snapshot));
      assertTrue(response("/", old).startsWith("HTTP/1.1 401"));
      LanProxyService.stop(18);
      assertTrue(LanProxyService.isBound());
      assertTrue(response("/", LanProxyService.getLanToken(null)).startsWith("HTTP/1.1 200"));
    }
  }

  @Test public void secondSameAppCannotStealTheFixedSharedPort() throws Exception {
    // Isolate static app state just as two Android processes do. Both execute
    // the same compiled production proxy; Android permission/context are stubs.
    // The fixed shared 3080 has no silent fallback: the second same-app
    // listener must fail visibly instead of quietly moving to another port or
    // disturbing the first owner.
    URL location = LanProxyService.class.getProtectionDomain().getCodeSource().getLocation();
    try (java.net.URLClassLoader other = new java.net.URLClassLoader(
            new URL[] {location}, ClassLoader.getPlatformClassLoader());
         Backend first = new Backend("first-app"); Backend second = new Backend("second-app")) {
      Class<?> proxy = other.loadClass("com.deepseekharness.app.LanProxyService");
      Class<?> context = other.loadClass("android.content.Context");
      java.lang.reflect.Method otherStop = proxy.getMethod("stop");
      try {
        start(first, 21);
        int firstPort = LanProxyService.port(21);
        String firstToken = LanProxyService.getLanToken(null);
        assertEquals(true, proxy.getMethod("setDshAuthCookie", String.class, long.class).invoke(null, COOKIE, 22L));
        proxy.getMethod("start", String.class, context, int.class, long.class)
            .invoke(null, null, context.getConstructor(String.class).newInstance(VERIFIER), second.server.getLocalPort(), 22L);
        java.lang.reflect.Method otherPort = proxy.getMethod("port", long.class);
        Thread.sleep(1500);
        assertEquals("second same-app listener must fail visibly on the busy shared port",
            0, ((Integer) otherPort.invoke(null, 22L)).intValue());
        assertTrue(new String(requestAt(firstPort, "/", firstToken, false), StandardCharsets.UTF_8).endsWith("first-app"));
        assertTrue("first owner keeps serving after the failed second bind",
            new String(requestAt(firstPort, "/", firstToken, false), StandardCharsets.UTF_8).endsWith("first-app"));
        LanProxyService.stop(21);
        assertEquals(0, LanProxyService.port(21));
      } finally { otherStop.invoke(null); }
    }
  }

  static android.content.Context rememberedContext() {
    android.content.Context ctx = new android.content.Context(VERIFIER);
    ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putBoolean("lan_remember_devices", true).apply();
    return ctx;
  }

  static android.content.Context openPolicyContext() {
    android.content.Context ctx = new android.content.Context(VERIFIER);
    ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putString("lan_policy", "open").apply();
    return ctx;
  }

  static void resolveConnectHost(long generation) throws Exception {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
    assertTrue("fixture LAN listener did not bind", LanProxyService.isBound());
    java.util.List<String> bound = LanProxyService.boundAddresses(generation);
    CONNECT_HOST = bound.isEmpty() ? null : bound.get(0);
    assertNotNull("no bound LAN address provides the DI test IP", CONNECT_HOST);
  }

  static String pairCookieFrom(String reply) {
    for (String line : reply.split("\r\n"))
      if (line.startsWith("Set-Cookie: dsha_pair=")) return line.substring("Set-Cookie: ".length()).split(";", 2)[0];
    throw new AssertionError("missing pairing cookie: " + reply);
  }

  static String pairLogin(String pair) throws Exception {
    // Like cookieFrom, the extracted value already carries its cookie name.
    int port = LanProxyService.port();
    try (Socket socket = new Socket(CONNECT_HOST, port)) {
      socket.setSoTimeout(4000);
      String header = "GET / HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + port + "\r\nConnection: close\r\n"
          + "Cookie: " + pair + "\r\n\r\n";
      socket.getOutputStream().write(header.getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  static String rawNamedHost(String host, String headers) throws Exception {
    int port = LanProxyService.port();
    try (Socket socket = new Socket(CONNECT_HOST, port)) {
      socket.setSoTimeout(5000);
      socket.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + host
          + "\r\nConnection: close\r\n" + headers + "\r\n").getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test public void globalOpenPolicyServesWithoutPasswordAndPasswordExceptionOverrides() throws Exception {
    // Global "no password on all interfaces": unauthenticated requests are
    // served directly (200) with NO session cookie minted, so nothing issued
    // here can ever authorize a password-gated interface.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("open-global")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 50));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 50);
      resolveConnectHost(50);
      String direct = raw("GET", "/", "");
      assertTrue(direct.startsWith("HTTP/1.1 200"));
      assertTrue(direct.endsWith("open-global"));
      assertFalse("open mode must not mint any session credential", direct.contains("dsha_lan="));
      assertFalse("open mode must not pair devices without a password", direct.contains("dsha_pair="));
      // A per-interface exception back to password revokes open access
      // immediately: restart, then the same address demands the password.
      String ifName = LanProxyService.boundInterfaces(50).get(CONNECT_HOST);
      assertNotNull("bound address must resolve to an interface", ifName);
      ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
          .edit().putString("lan_iface_modes", ifName + "=password").apply();
      try (Backend backend2 = new Backend("open-overridden")) {
        LanProxyService.stopLanListener();
        assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 51));
        LanProxyService.start(null, ctx, backend2.server.getLocalPort(), 51);
        resolveConnectHost(51);
        assertTrue(raw("GET", "/", "").startsWith("HTTP/1.1 401"));
        String relogin = login(PASSWORD);
        assertTrue(relogin.startsWith("HTTP/1.1 303"));
        String authed = cookieFrom(relogin);
        String forwarded =
            new String(requestAt(LanProxyService.port(), "/", authed.substring("dsha_lan=".length()), false), StandardCharsets.UTF_8);
        assertTrue(forwarded.endsWith("open-overridden"));
        // Turning the exception off unbinds that interface with no residual
        // exposure, while inheriting interfaces keep serving.
        String offAddr = CONNECT_HOST;
        ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
            .edit().putString("lan_iface_modes", ifName + "=off").apply();
        try (Backend backend3 = new Backend("open-again")) {
          LanProxyService.stopLanListener();
          assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 52));
          LanProxyService.start(null, ctx, backend3.server.getLocalPort(), 52);
          resolveConnectHost(52);
          assertFalse("off interface must not stay bound",
              LanProxyService.boundAddresses(52).contains(offAddr));
          // No residual exposure on the disabled interface: either the
          // connection is refused (nothing listens there) or, when an
          // unrelated process holds the wildcard on this host, its answer
          // must carry no DSHA credential, reason or backend body.
          boolean residual = false;
          try (Socket probe = new Socket()) {
            probe.connect(new InetSocketAddress(offAddr, LanProxyService.port()), 2000);
            probe.setSoTimeout(2000);
            probe.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + offAddr + ":" + LanProxyService.port()
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String reply = new String(probe.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            residual = reply.contains("dsha_lan=") || reply.contains("dsha_pair=")
                || reply.contains("X-Dsha-Lan-Reason") || reply.contains("SPIG Harness LAN")
                || reply.endsWith("open-again");
          } catch (java.io.IOException expected) {
            // Refused: nothing listens on the disabled address. Clean.
          }
          assertFalse("disabled interface must not serve DSHA content", residual);
          assertTrue("inheriting interfaces keep serving",
              raw("GET", "/", "").startsWith("HTTP/1.1 200"));
          // The password session minted before the mode change is revoked by
          // the restart: flip the interface back to password and it must no
          // longer authorize anything.
          ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
              .edit().putString("lan_iface_modes", ifName + "=password").apply();
          try (Backend backend4 = new Backend("open-revoked")) {
            LanProxyService.stopLanListener();
            assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 53));
            LanProxyService.start(null, ctx, backend4.server.getLocalPort(), 53);
            resolveConnectHost(53);
            assertTrue("revoked password session must not authorize anything",
                raw("GET", "/", "Cookie: " + authed + "\r\n").startsWith("HTTP/1.1 401"));
            String relogin2 = login(PASSWORD);
            assertTrue(relogin2.startsWith("HTTP/1.1 303"));
          }
        }
      }
    }
  }

  @Test public void operatorAllowlistedHostnamesServeWithPasswordWhileOthersStayClosed() throws Exception {
    // Hostnames never pass unless the operator allowlisted them for the
    // accepting socket's interface. Auth still applies normally on top.
    android.content.Context ctx = context();
    try (Backend backend = new Backend("named-host")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 60));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 60);
      resolveConnectHost(60);
      String ifName = LanProxyService.boundInterfaces(60).get(CONNECT_HOST);
      assertNotNull("bound address must resolve to an interface", ifName);
      ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
          .edit().putString("lan_hostnames", ifName + "=oneplus15,phone.tailnet.ts.net").apply();
      LanProxyService.stopLanListener();
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 61));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 61);
      resolveConnectHost(61);
      int port = LanProxyService.port();
      // Unconfigured names, near-miss prefixes and the wrong port stay closed.
      assertTrue(rawNamedHost("otherbox:" + port, "").startsWith("HTTP/1.1 403"));
      assertTrue(rawNamedHost("oneplusends:" + port, "").startsWith("HTTP/1.1 403"));
      assertTrue(rawNamedHost("oneplus15:" + (port + 1), "").startsWith("HTTP/1.1 403"));
      assertTrue(rawBareHostname("oneplus15").startsWith("HTTP/1.1 403"));
      // Allowlisted short name and MagicDNS name both pass Host validation,
      // then follow the normal password + session-cookie flow end to end.
      for (String name : new String[] {"oneplus15", "phone.tailnet.ts.net", "OnePlus15", "oneplus15."}) {
        String denied = rawNamedHost(name + ":" + port, "");
        assertTrue("password still required over hostname", denied.startsWith("HTTP/1.1 401"));
        String reply = rawNamedHost(name + ":" + port, "Authorization: " + basic(PASSWORD) + "\r\n");
        assertTrue(reply.startsWith("HTTP/1.1 303"));
        String session = cookieFrom(reply);
        String body =
            new String(
                requestNamedHost(name, port, session.substring("dsha_lan=".length())),
                StandardCharsets.UTF_8);
        assertTrue(body.endsWith("named-host"));
      }
      // Backend must receive the dsh cookie, never the LAN session: check one
      // backend request carried the fixture cookie and no password.
      HttpProtocol.Head request = backend.requests.poll(2, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals(COOKIE, request.value("Cookie"));
      assertTrue(request.value("Authorization").isEmpty());
    }
  }

  static String rawBareHostname(String name) throws Exception {
    // A registration without an explicit port can never match a listener.
    return rawNamedHost(name, "");
  }

  static byte[] requestNamedHost(String name, int port, String token) throws Exception {
    try (Socket socket = new Socket(CONNECT_HOST, port)) {
      socket.setSoTimeout(4000);
      String header = "GET / HTTP/1.1\r\nHost: " + name + ":" + port + "\r\nConnection: close\r\n"
          + "Cookie: dsha_lan=" + token + "\r\n\r\n";
      socket.getOutputStream().write(header.getBytes(StandardCharsets.US_ASCII));
      return socket.getInputStream().readAllBytes();
    }
  }

  static android.content.Context freshContext() {
    return new android.content.Context();
  }

  /** Minimal fake VPN DNS: PTR 100.114.88.45 and its forward A, nothing else. */
  static final class FakeVpnDns implements AutoCloseable {
    final java.net.DatagramSocket socket;
    final Thread worker;
    final java.util.concurrent.atomic.AtomicBoolean running =
        new java.util.concurrent.atomic.AtomicBoolean(true);

    FakeVpnDns() throws Exception {
      socket = new java.net.DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1"));
      worker =
          new Thread(
              () -> {
                byte[] buffer = new byte[512];
                while (running.get()) {
                  try {
                    java.net.DatagramPacket query =
                        new java.net.DatagramPacket(buffer, buffer.length);
                    socket.receive(query);
                    byte[] request =
                        java.util.Arrays.copyOf(query.getData(), query.getLength());
                    byte[] reply = answer(request);
                    if (reply == null) continue;
                    socket.send(
                        new java.net.DatagramPacket(
                            reply, reply.length, query.getAddress(), query.getPort()));
                  } catch (Exception closed) {
                    return;
                  }
                }
              },
              "lan-fixture-fakedns");
      worker.setDaemon(true);
      worker.start();
    }

    int port() {
      return socket.getLocalPort();
    }

    static byte[] answer(byte[] request) throws Exception {
      if (request.length < 14) return null;
      int id = ((request[0] & 0xff) << 8) | (request[1] & 0xff);
      StringBuilder name = new StringBuilder();
      int pos = 12;
      while (pos < request.length && request[pos] != 0) {
        int length = request[pos] & 0xff;
        if (length > 63 || pos + 1 + length >= request.length) return null;
        if (name.length() > 0) name.append('.');
        name.append(new String(request, pos + 1, length, StandardCharsets.US_ASCII));
        pos += 1 + length;
      }
      if (pos + 5 > request.length) return null;
      int qtype = ((request[request.length - 4] & 0xff) << 8) | (request[request.length - 3] & 0xff);
      String qname = name.toString();
      byte[] rdata;
      if (qtype == 12 && qname.equals("45.88.114.100.in-addr.arpa")) {
        rdata = encode("oneplus15.tailnet.ts.net");
      } else if (qtype == 1 && qname.equals("oneplus15.tailnet.ts.net")) {
        rdata = new byte[] {(byte) 100, (byte) 114, 88, 45};
      } else {
        return nxdomain(id, request);
      }
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      out.write((id >> 8) & 0xff);
      out.write(id & 0xff);
      out.write(0x81);
      out.write(0x80);
      out.write(0);
      out.write(1);
      out.write(0);
      out.write(1);
      out.write(0);
      out.write(0);
      out.write(0);
      out.write(0);
      out.write(request, 12, request.length - 12);
      out.write(0xC0);
      out.write(0x0C);
      out.write((qtype >> 8) & 0xff);
      out.write(qtype & 0xff);
      out.write(0);
      out.write(1);
      out.write(0);
      out.write(0);
      out.write(0);
      out.write(60);
      out.write((rdata.length >> 8) & 0xff);
      out.write(rdata.length & 0xff);
      out.write(rdata, 0, rdata.length);
      return out.toByteArray();
    }

    static byte[] encode(String name) throws Exception {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      for (String label : name.split("\\.", -1)) {
        out.write(label.length());
        out.write(label.getBytes(StandardCharsets.US_ASCII));
      }
      out.write(0);
      return out.toByteArray();
    }

    static byte[] nxdomain(int id, byte[] request) throws Exception {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      out.write((id >> 8) & 0xff);
      out.write(id & 0xff);
      out.write(0x81);
      out.write(0x83);
      // QDCOUNT=1, ANCOUNT=NSCOUNT=ARCOUNT=0, then the echoed question.
      out.write(new byte[] {0, 1, 0, 0, 0, 0, 0, 0}, 0, 8);
      out.write(request, 12, request.length - 12);
      return out.toByteArray();
    }

    public void close() throws Exception {
      running.set(false);
      socket.close();
      worker.join(2000);
    }
  }

  @Test public void discoveryAloneNeverTouchesAllowlistNorPrefs() throws Exception {
    // 隔离其他测试留下的 403 限流窗口，保留真实计数器增量断言。
    java.lang.reflect.Method reset = com.deepseekharness.app.util.LanRefusalThrottle.class
        .getDeclaredMethod("resetForTests");
    reset.setAccessible(true);
    reset.invoke(null);
    // Full suggestion flow against a fake VPN DNS: even a successful
    // confirmation must not alter the Host allowlist, prefs, serving or logs.
    // A merely suggested name stays 403 until the operator adopts it.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("suggest-inert");
        FakeVpnDns dns = new FakeVpnDns()) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 95));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 95);
      resolveConnectHost(95);
      int port = LanProxyService.port();
      java.util.Map<String, ?> prefsBefore =
          new java.util.LinkedHashMap<>(
              ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
                  .getAll());
      long busyBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long bad403Before = refusedCount(403, "BAD_REQUEST", "refusal");
      int refusalLinesBefore = refusalLines().size();
      int backendBefore = backend.requests.size();
      java.net.InetSocketAddress server =
          new java.net.InetSocketAddress(
              java.net.InetAddress.getByName("127.0.0.1"), dns.port());
      java.util.List<String> probed =
          com.deepseekharness.app.util.LanTailnetSuggester.probe(
              "100.114.88.45",
              java.util.Collections.singletonList(server),
              java.util.Collections.singletonList("tailnet.ts.net"),
              1500,
              null);
      assertEquals(
          java.util.Arrays.asList("oneplus15.tailnet.ts.net", "oneplus15"), probed);
      // Synthetic network identity tokens: same object = same VPN, distinct
      // objects = different VPNs (mirrors android.net.Network equality).
      Object vpnA = new Object();
      Object vpnB = new Object();
      assertTrue(
          com.deepseekharness.app.util.LanTailnetSuggester.adopt(
              "tun0", "100.114.88.45", probed, 1_000_000L, Set.of("100.114.88.45"), vpnA));
      assertEquals(
          probed,
          com.deepseekharness.app.util.LanTailnetSuggester.peek(
              "tun0", "100.114.88.45", vpnA, 1_000_000L));
      // Same ifName+IP on another VPN never hits: the suggestion is bound to
      // the network that produced it.
      assertTrue(
          com.deepseekharness.app.util.LanTailnetSuggester.peek(
                  "tun0", "100.114.88.45", vpnB, 1_000_000L)
              .isEmpty());
      assertFalse(
          com.deepseekharness.app.util.LanTailnetSuggester.adopt(
              "tun0", "100.114.88.45", probed, 1_000_000L, Set.of("100.114.88.45"), null));
      // Discovery alone wrote nothing: prefs identical, no counters, no log.
      assertEquals(
          prefsBefore,
          ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
              .getAll());
      assertEquals("no stream refusal", busyBefore, refusedCount(503, "PROXY_BUSY", "stream"));
      assertEquals("no 403 refusal yet", bad403Before, refusedCount(403, "BAD_REQUEST", "refusal"));
      assertEquals("discovery itself is silent", refusalLinesBefore, refusalLines().size());
      // Numeric serving works; the merely suggested names stay closed, each
      // logging exactly its own expected 403 line and nothing else.
      assertTrue(raw("GET", "/", "").startsWith("HTTP/1.1 200"));
      assertTrue(
          rawNamedHost("oneplus15.tailnet.ts.net:" + port, "").startsWith("HTTP/1.1 403"));
      assertTrue(rawNamedHost("oneplus15:" + port, "").startsWith("HTTP/1.1 403"));
      assertEquals(
          "suggestions are not authorizations",
          bad403Before + 2,
          refusedCount(403, "BAD_REQUEST", "refusal"));
      java.util.List<String> newLines =
          refusalLines().subList(refusalLinesBefore, refusalLines().size());
      // The 5s throttle emits the first 403 immediately (total=1) and
      // accumulates the second silently; the counter delta (+2) proves the
      // accumulation and the window-expiry summary is pinned by unit tests.
      assertEquals(1, newLines.size());
      assertTrue("only the deliberate 403s may log: " + newLines.get(0),
          newLines.get(0).contains("status=403 reason=BAD_REQUEST branch=refusal"));
      assertTrue("first-emit semantics: " + newLines.get(0),
          newLines.get(0).contains("total=1 suppressed=0"));
      assertEquals("only the numeric probe reached the backend",
          backendBefore + 1, backend.requests.size());
      // A swap drops the stale suggestion instead of reapplying it.
      com.deepseekharness.app.util.LanTailnetSuggester.prune(Set.of("wlan0"));
      assertTrue(
          com.deepseekharness.app.util.LanTailnetSuggester.peek(
                  "tun0", "100.114.88.45", vpnA, 1_000_000L)
              .isEmpty());
    }
  }

  static com.deepseekharness.app.core.ConfigStore storeOf(android.content.Context ctx) {
    return new com.deepseekharness.app.core.ConfigStore(ctx);
  }

  @Test public void freshInstallDefaultsToOpenLanWithoutPasswordOrPairing() throws Exception {
    android.content.Context ctx = freshContext();
    com.deepseekharness.app.core.ConfigStore config = storeOf(ctx);
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.FRESH_APPLY,
        config.ensureForkLanDefaults());
    assertTrue("fresh installs are enabled without manual activation", config.isLanMode());
    assertEquals(com.deepseekharness.app.util.LanMode.OPEN, config.lanPolicy());
    assertFalse(config.hasLanPassword());
    assertTrue(config.lanPairings().isEmpty());
    assertEquals("fork decision is recorded exactly once",
        com.deepseekharness.app.util.LanForkDefaults.Decision.ALREADY_DECIDED,
        config.ensureForkLanDefaults());
    assertTrue(config.isLanMode());
  }

  @Test public void explicitLegacyConfigIsNeverReinterpreted() throws Exception {
    // Explicit master-off survives the fork default.
    android.content.Context off = freshContext();
    off.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putBoolean("lan_mode", false).apply();
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(off).ensureForkLanDefaults());
    assertFalse(storeOf(off).isLanMode());
    // Explicit password mode survives too, and stays password-gated.
    android.content.Context locked = freshContext();
    locked.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putString("lan_policy", "password").apply();
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(locked).ensureForkLanDefaults());
    assertFalse(storeOf(locked).isLanMode());
    // A corrupt stored value counts as prior config: fail closed, never open.
    android.content.Context corrupt = freshContext();
    corrupt.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putString("lan_policy", "???").apply();
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(corrupt).ensureForkLanDefaults());
    assertFalse(storeOf(corrupt).isLanMode());
  }

  @Test public void priorUseEvidenceIsNeverReinterpretedAsFresh() throws Exception {
    // Onboarded before.
    android.content.Context welcomed = freshContext();
    new com.deepseekharness.app.core.ConfigStore(welcomed).setWelcomed(true);
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(welcomed).ensureForkLanDefaults());
    assertFalse(storeOf(welcomed).isLanMode());
    // Restored API key (backups never carry LAN keys).
    android.content.Context restored = freshContext();
    restored.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putString("api_key", "ciphertext").apply();
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(restored).ensureForkLanDefaults());
    assertFalse(storeOf(restored).isLanMode());
    // Updated app (never a fresh install).
    android.content.Context updated = freshContext();
    updated.lastUpdateTime = updated.firstInstallTime + 60_000L;
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(updated).ensureForkLanDefaults());
    assertFalse(storeOf(updated).isLanMode());
    // Stale install with wiped prefs (corruption), not a fresh install.
    android.content.Context wiped = freshContext();
    wiped.firstInstallTime = System.currentTimeMillis() - 72L * 3600L * 1000L;
    wiped.lastUpdateTime = wiped.firstInstallTime;
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.LEGACY_KEPT,
        storeOf(wiped).ensureForkLanDefaults());
    assertFalse(storeOf(wiped).isLanMode());
  }

  @Test public void passwordGatedInstallRefusesPasswordlessBootBind() throws Exception {
    // Global password mode without a password verifier must never bind,
    // with or without dsh auth: fail closed exactly like before.
    android.content.Context ctx = freshContext();
    ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
        .edit().putString("lan_policy", "password").apply();
    LanProxyService.stop(0);
    LanProxyService.start(null, ctx, com.deepseekharness.app.util.LanPortPolicy.SHARED_PORT, 0);
    Thread.sleep(300);
    assertFalse(LanProxyService.isBound());
  }

  @Test public void bootBindsOpenListenerWithoutLocalAuthAndUpgradesOnBackendReady() throws Exception {
    // Fresh fork install: open policy, no password, no dsh auth. The boot
    // path must bind without opening any workspace or exchanging auth.
    android.content.Context ctx = freshContext();
    assertEquals(com.deepseekharness.app.util.LanForkDefaults.Decision.FRESH_APPLY,
        storeOf(ctx).ensureForkLanDefaults());
    LanProxyService.stop(0);
    LanProxyService.start(null, ctx, com.deepseekharness.app.util.LanPortPolicy.SHARED_PORT, 0);
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
    assertTrue("boot must bind without local auth or password", LanProxyService.isBound());
    // No backend auth yet: fail closed with 503, never 401/403, never proxied.
    java.util.List<String> usable =
        com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().addresses();
    assertFalse(usable.isEmpty());
    String bootHost = usable.get(0);
    String refused;
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress(bootHost, com.deepseekharness.app.util.LanPortPolicy.SHARED_PORT), 2000);
      socket.setSoTimeout(4000);
      socket.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + bootHost + ":"
          + com.deepseekharness.app.util.LanPortPolicy.SHARED_PORT
          + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      refused = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
    assertTrue(refused.startsWith("HTTP/1.1 503"));
    assertTrue(refused.contains("X-Dsha-Lan-Reason: backend-auth-not-ready"));
    // The backend boots later with real auth: the listener upgrades in place
    // and serves open, still without any password.
    try (Backend backend = new Backend("boot-upgraded")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 77));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 77);
      resolveConnectHost(77);
      String direct = raw("GET", "/", "");
      assertTrue(direct.startsWith("HTTP/1.1 200"));
      assertTrue(direct.endsWith("boot-upgraded"));
      assertFalse(direct.contains("dsha_lan="));
    }
  }

  @Test public void disablingLanKeepsLoopbackServing() throws Exception {
    // Turning LAN off must close only the externally reachable listener: the
    // loopback backend keeps serving and dsh auth stays valid.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("loopback-survives")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 78));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 78);
      resolveConnectHost(78);
      assertTrue(raw("GET", "/", "").endsWith("loopback-survives"));
      LanProxyService.stopLanListener();
      assertFalse(LanProxyService.isBound());
      assertTrue("disabling LAN retains dsh authentication",
          LanProxyService.hasDshAuth(78));
      // Loopback backend answers directly, untouched by the LAN shutdown.
      String loopback;
      try (Socket socket = new Socket()) {
        socket.connect(new InetSocketAddress("127.0.0.1", backend.server.getLocalPort()), 2000);
        socket.setSoTimeout(4000);
        socket.getOutputStream().write(("GET / HTTP/1.1\r\nHost: 127.0.0.1:"
            + backend.server.getLocalPort() + "\r\nConnection: close\r\nCookie: "
            + COOKIE + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        loopback = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      }
      assertTrue(loopback.startsWith("HTTP/1.1 200"));
      assertTrue(loopback.endsWith("loopback-survives"));
    }
  }

  static long refusedCount(int status, String reason, String branch) {
    // Process-lifetime refusal counters: tests assert deltas, never absolutes.
    Number value =
        LanProxyService.resourceMetrics().get("refused_" + status + "_" + reason + "_" + branch);
    return value == null ? 0 : value.longValue();
  }

  static java.util.List<String> refusalLines() {
    // The host android.util.Log stub records every line for assertions.
    return new java.util.ArrayList<>(android.util.Log.LINES);
  }

  static boolean hasRefusalLine(int status, String reason, String branch) {
    String needle = "status=" + status + " reason=" + reason + " branch=" + branch;
    for (String line : refusalLines()) if (line.contains(needle)) return true;
    return false;
  }

  static long dispatchCount(String key) {
    Number value = LanProxyService.resourceMetrics().get(key);
    return value == null ? 0 : value.longValue();
  }

  static void stallRelease(Backend backend) {
    backend.stallOpen.countDown();
  }

  static void awaitConnections(long expected) throws Exception {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (dispatchCount("connections") != expected && System.nanoTime() < until) Thread.sleep(25);
    assertEquals("client connections must drain", expected, dispatchCount("connections"));
  }

  @Test public void syntheticTabClosesSseDuringSilenceAndReopensWithoutLeak() throws Exception {
    // One synthetic tab: open an SSE, close it mid-silence, reopen. Bounded
    // and well-formed: no floods, no malformed traffic. The old client's
    // ticket and stream slot must drain once the server side completes;
    // reopening must work, with no accumulated refusals or log spam.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("sse-cycle")) {
      backend.stallHoldMs = 800;
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 91));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 91);
      resolveConnectHost(91);
      int port = LanProxyService.port();
      long streamBefore = dispatchCount("rejectedStream");
      long busyStreamBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long bad400Before = refusedCount(400, "BAD_REQUEST", "refusal");
      int refusalLinesBefore = refusalLines().size();
      int backendBefore = backend.requests.size();
      for (int cycle = 0; cycle < 3; cycle++) {
        long arrivalsBefore = backend.stallArrivals.get();
        String head;
        try (Socket socket = new Socket(CONNECT_HOST, port)) {
          socket.setSoTimeout(5000);
          socket.getOutputStream().write(("GET /stall-cycle-" + cycle + " HTTP/1.1\r\nHost: "
              + CONNECT_HOST + ":" + port + "\r\nAccept: text/event-stream\r\n"
              + "Connection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
          HttpProtocol.Head response = HttpProtocol.readHead(socket.getInputStream(), socket,
              HttpProtocol.LAN, HttpProtocol.deadline(5000), false);
          assertEquals(200, response.status);
          head = "HTTP/1.1 200";
          assertEquals("backend must have taken the stream slot",
              arrivalsBefore + 1, backend.stallArrivals.get());
          // Close mid-silence: the server side is still holding quietly.
        }
        assertTrue(head.startsWith("HTTP/1.1 200"));
        awaitConnections(0);
      }
      // Reopen on the freed lane: proves slots were really released.
      try (Socket socket = new Socket(CONNECT_HOST, port)) {
        socket.setSoTimeout(5000);
        socket.getOutputStream().write(("GET /stall-cycle-again HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
            + port + "\r\nAccept: text/event-stream\r\nConnection: keep-alive\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        HttpProtocol.Head response = HttpProtocol.readHead(socket.getInputStream(), socket,
            HttpProtocol.LAN, HttpProtocol.deadline(5000), false);
        assertEquals(200, response.status);
      }
      awaitConnections(0);
      stallRelease(backend);
      assertEquals("no stream refusal may fire on clean open/close cycles",
          streamBefore, dispatchCount("rejectedStream"));
      assertEquals("no proxy-busy may fire on clean open/close cycles",
          busyStreamBefore, refusedCount(503, "PROXY_BUSY", "stream"));
      assertEquals("no bad-request may fire on clean open/close cycles",
          bad400Before, refusedCount(400, "BAD_REQUEST", "refusal"));
      assertEquals("clean cycles must not spam the refusal log",
          refusalLinesBefore, refusalLines().size());
      assertEquals("every opened SSE must have reached the backend",
          backendBefore + 4, backend.requests.size());
    }
  }

  @Test public void ordinaryBrowserTrafficNeverTripsRefusalCounters() throws Exception {
    // Bounded, ordinary shapes only: browser-like parallel GETs, one
    // EventSource-shaped fetch and one WebSocket handshake. No floods, no
    // slowloris, no malformed bytes. Quotas must be sufficient for this.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("ordinary")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 80));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 80);
      resolveConnectHost(80);
      int port = LanProxyService.port();
      long busyStreamBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long busyHandoffBefore = refusedCount(503, "PROXY_BUSY", "handoff");
      long busyRequestBefore = refusedCount(503, "PROXY_BUSY", "request");
      long bad400Before = refusedCount(400, "BAD_REQUEST", "refusal");
      long bad403Before = refusedCount(403, "BAD_REQUEST", "refusal");
      long bad431Before = refusedCount(431, "BAD_REQUEST", "refusal");
      long streamBefore = dispatchCount("rejectedStream");
      long requestBefore = dispatchCount("rejectedRequest");
      long acceptBefore = dispatchCount("rejectedAccept");
      int refusalLinesBefore = refusalLines().size();
      java.util.concurrent.ExecutorService traffic =
          java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
            Thread thread = new Thread(r, "lan-fixture-traffic");
            thread.setDaemon(true);
            return thread;
          });
      try {
        java.util.List<java.util.concurrent.Future<String>> replies = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
          final int round = i;
          for (int j = 0; j < 3; j++) {
            replies.add(traffic.submit(() -> {
              try (Socket socket = new Socket(CONNECT_HOST, port)) {
                socket.setSoTimeout(5000);
                String extra = round == 0 ? "Accept: text/event-stream\r\n" : "";
                socket.getOutputStream().write(("GET /ordinary-" + round + " HTTP/1.1\r\nHost: "
                    + CONNECT_HOST + ":" + port + "\r\nConnection: close\r\n" + extra + "\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
                return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
              }
            }));
          }
        }
        // One WebSocket handshake with a short echo exchange, then clean close.
        replies.add(traffic.submit(() -> {
          try (Socket socket = new Socket(CONNECT_HOST, port)) {
            socket.setSoTimeout(5000);
            // Ordinary browsers always send Origin on a WS handshake; a
            // missing Origin is correctly refused (fail closed).
            socket.getOutputStream().write(("GET /upgrade HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
                + port + "\r\nOrigin: http://" + CONNECT_HOST + ":" + port + "\r\n"
                + "Sec-Fetch-Site: same-origin\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            HttpProtocol.Head head = HttpProtocol.readHead(socket.getInputStream(), socket,
                HttpProtocol.LAN, HttpProtocol.deadline(5000), false);
            if (head.status != 101) return "HTTP/1.1 " + head.status;
            // The fixture backend echoes raw bytes without parsing WS framing.
            socket.getOutputStream().write("ABC".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] echo = socket.getInputStream().readNBytes(3);
            return "HTTP/1.1 101 echo=" + new String(echo, StandardCharsets.US_ASCII);
          }
        }));
        int ok = 0;
        for (java.util.concurrent.Future<String> reply : replies) {
          String body = reply.get(15, TimeUnit.SECONDS);
          if (body.startsWith("HTTP/1.1 200") && body.endsWith("ordinary")) ok++;
          if (body.equals("HTTP/1.1 101 echo=ABC")) ok++;
        }
        assertEquals("every ordinary request must succeed", replies.size(), ok);
      } finally {
        traffic.shutdownNow();
      }
      assertEquals("ordinary traffic must not hit the stream lane cap",
          streamBefore, dispatchCount("rejectedStream"));
      assertEquals("ordinary traffic must not hit the request lane cap",
          requestBefore, dispatchCount("rejectedRequest"));
      assertEquals("ordinary traffic must not hit the accept cap",
          acceptBefore, dispatchCount("rejectedAccept"));
      assertEquals("no stream proxy-busy may fire under ordinary traffic",
          busyStreamBefore, refusedCount(503, "PROXY_BUSY", "stream"));
      assertEquals("no handoff proxy-busy may fire under ordinary traffic",
          busyHandoffBefore, refusedCount(503, "PROXY_BUSY", "handoff"));
      assertEquals("no request proxy-busy may fire under ordinary traffic",
          busyRequestBefore, refusedCount(503, "PROXY_BUSY", "request"));
      assertEquals("ordinary traffic is well-formed (400)", bad400Before,
          refusedCount(400, "BAD_REQUEST", "refusal"));
      assertEquals("ordinary traffic is well-formed (403)", bad403Before,
          refusedCount(403, "BAD_REQUEST", "refusal"));
      assertEquals("ordinary traffic is well-formed (431)", bad431Before,
          refusedCount(431, "BAD_REQUEST", "refusal"));
      assertEquals("concurrent ordinary traffic must not spam the refusal log",
          refusalLinesBefore, refusalLines().size());
    }
  }

  @Test public void concurrentEventStreamsRefuseExactlyPastCapacity() throws Exception {
    // Bounded mechanism check with ordinary shapes: the stream lane holds 8
    // threads with no queue, so the 9th concurrent streamable request is
    // refused with proxy-busy while every other lane stays untouched.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("stream-cap")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 81));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 81);
      resolveConnectHost(81);
      int port = LanProxyService.port();
      long busyStreamBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long busyHandoffBefore = refusedCount(503, "PROXY_BUSY", "handoff");
      long busyRequestBefore = refusedCount(503, "PROXY_BUSY", "request");
      long bad400Before = refusedCount(400, "BAD_REQUEST", "refusal");
      long streamBefore = dispatchCount("rejectedStream");
      long requestBefore = dispatchCount("rejectedRequest");
      int refusalLinesBefore = refusalLines().size();
      java.util.concurrent.ExecutorService holders =
          java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
            Thread thread = new Thread(r, "lan-fixture-holder");
            thread.setDaemon(true);
            return thread;
          });
      java.util.List<java.util.concurrent.Future<String>> held =
          new java.util.ArrayList<>();
      try {
        for (int i = 0; i < 8; i++) {
          final int n = i;
          held.add(holders.submit(() -> {
            try (Socket socket = new Socket(CONNECT_HOST, port)) {
              socket.setSoTimeout(15000);
              socket.getOutputStream().write(("GET /stall-" + n + " HTTP/1.1\r\nHost: "
                  + CONNECT_HOST + ":" + port + "\r\nAccept: text/event-stream\r\n"
                  + "Connection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
              return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            }
          }));
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (backend.stallArrivals.get() < 8 && System.nanoTime() < until) Thread.sleep(20);
        assertEquals("all eight stream slots must be held", 8, backend.stallArrivals.get());
        String ninth;
        try (Socket socket = new Socket(CONNECT_HOST, port)) {
          socket.setSoTimeout(5000);
          socket.getOutputStream().write(("GET /stall-9 HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
              + port + "\r\nAccept: text/event-stream\r\nConnection: keep-alive\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
          ninth = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue("the ninth concurrent stream must be refused", ninth.startsWith("HTTP/1.1 503"));
        assertTrue(ninth.contains("X-Dsha-Lan-Reason: proxy-busy"));
        assertEquals(streamBefore + 1, dispatchCount("rejectedStream"));
        assertEquals(busyStreamBefore + 1, refusedCount(503, "PROXY_BUSY", "stream"));
        assertEquals("handoff lane must be untouched", busyHandoffBefore,
            refusedCount(503, "PROXY_BUSY", "handoff"));
        assertEquals("short lane must be untouched", requestBefore, dispatchCount("rejectedRequest"));
        assertEquals("short proxy-busy must be untouched", busyRequestBefore,
            refusedCount(503, "PROXY_BUSY", "request"));
        assertEquals("malformed family must be untouched", bad400Before,
            refusedCount(400, "BAD_REQUEST", "refusal"));
        // The refusal is logged once, unequivocally, with reason AND branch —
        // and the line carries no addresses, hosts, cookies or tokens.
        assertTrue("logcat must record reason and branch",
            hasRefusalLine(503, "PROXY_BUSY", "stream"));
        for (String line : refusalLines().subList(refusalLinesBefore, refusalLines().size())) {
          assertFalse("refusal log must not leak the peer address: " + line,
              line.contains(CONNECT_HOST));
          assertFalse("refusal log must not leak credentials: " + line,
              line.contains("dsha_") || line.contains("Cookie"));
          assertFalse("refusal log must not leak URLs: " + line, line.contains("http"));
        }
      } finally {
        stallRelease(backend);
        holders.shutdownNow();
      }
      // After release the lane drains and ordinary streaming works again.
      for (java.util.concurrent.Future<String> reply : held)
        assertTrue(reply.get(15, TimeUnit.SECONDS).endsWith("stream-cap"));
      stallRelease(backend);
      String retry;
      try (Socket socket = new Socket(CONNECT_HOST, port)) {
        socket.setSoTimeout(5000);
        socket.getOutputStream().write(("GET /stall-again HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
            + port + "\r\nAccept: text/event-stream\r\nConnection: keep-alive\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        retry = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      }
      assertTrue(retry.startsWith("HTTP/1.1 200"));
    }
  }

  @Test public void chunkedRootDocumentSurvivesSaturatedStreams() throws Exception {
    // Field boot 5cd30e51: a common chunked GET / must be served while
    // persistent streams hold the pool. Bounded chunked responses stay inline
    // within the concurrency cap; only true SSE, upgrade tunnels and huge
    // fixed responses must leave for the stream pool. Framing alone proves
    // nothing about duration. Counts and statuses only; no names or contents.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("chunked-doc")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 100));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 100);
      resolveConnectHost(100);
      int port = LanProxyService.port();
      long handoffBefore = refusedCount(503, "PROXY_BUSY", "handoff");
      long streamBefore = refusedCount(503, "PROXY_BUSY", "stream");
      java.util.concurrent.ExecutorService holders =
          java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
            Thread thread = new Thread(r, "lan-fixture-holder");
            thread.setDaemon(true);
            return thread;
          });
      java.util.List<java.util.concurrent.Future<Void>> held =
          new java.util.ArrayList<>();
      try {
        for (int i = 0; i < 8; i++) {
          final int n = i;
          held.add(holders.submit(() -> {
            try (Socket socket = new Socket(CONNECT_HOST, port)) {
              socket.setSoTimeout(15000);
              socket.getOutputStream().write(("GET /stall-" + n + " HTTP/1.1\r\nHost: "
                  + CONNECT_HOST + ":" + port + "\r\nAccept: text/event-stream\r\n"
                  + "Connection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
              socket.getInputStream().readAllBytes();
              return null;
            }
          }));
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (backend.stallArrivals.get() < 8 && System.nanoTime() < until) Thread.sleep(20);
        assertEquals("all eight stream slots must be held", 8, backend.stallArrivals.get());
        String reply = raw("GET", "/chunked", "");
        assertTrue("a bounded chunked document must serve under stream saturation, got: "
            + reply.substring(0, Math.min(60, reply.length())), reply.startsWith("HTTP/1.1 200"));
        assertTrue("the document body must arrive intact", reply.contains("abc"));
        assertFalse("no proxy refusal may mark the document",
            reply.contains("X-Dsha-Lan-Reason"));
        assertEquals("no handoff refusal may fire", handoffBefore,
            refusedCount(503, "PROXY_BUSY", "handoff"));
        assertEquals("no stream refusal may fire", streamBefore,
            refusedCount(503, "PROXY_BUSY", "stream"));
      } finally {
        stallRelease(backend);
        holders.shutdownNow();
      }
      for (java.util.concurrent.Future<Void> h : held) h.get(15, TimeUnit.SECONDS);
    }
  }

  @Test public void directoryPickerListShapeUnaffectedByStreamSaturation() throws Exception {
    // Listing shape (small fixed POST + small fixed JSON): must stay 200
    // while streams are saturated, proving lane separation without naming
    // lanes from the header alone. Synthetic constant body; no real paths.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("list-shape")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 101));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 101);
      resolveConnectHost(101);
      int port = LanProxyService.port();
      java.util.concurrent.ExecutorService holders =
          java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
            Thread thread = new Thread(r, "lan-fixture-holder");
            thread.setDaemon(true);
            return thread;
          });
      java.util.List<java.util.concurrent.Future<Void>> held =
          new java.util.ArrayList<>();
      try {
        for (int i = 0; i < 8; i++) {
          final int n = i;
          held.add(holders.submit(() -> {
            try (Socket socket = new Socket(CONNECT_HOST, port)) {
              socket.setSoTimeout(15000);
              socket.getOutputStream().write(("GET /stall-" + n + " HTTP/1.1\r\nHost: "
                  + CONNECT_HOST + ":" + port + "\r\nAccept: text/event-stream\r\n"
                  + "Connection: keep-alive\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
              socket.getInputStream().readAllBytes();
              return null;
            }
          }));
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (backend.stallArrivals.get() < 8 && System.nanoTime() < until) Thread.sleep(20);
        assertEquals("all eight stream slots must be held", 8, backend.stallArrivals.get());
        String reply = rawPost("/api/directoryPicker/list", "{}");
        assertTrue("the listing shape must serve under stream saturation, got: "
            + reply.substring(0, Math.min(60, reply.length())), reply.startsWith("HTTP/1.1 200"));
        assertTrue("the fixed JSON body must arrive intact", reply.endsWith("{\"items\":[]}"));
        assertFalse("no proxy refusal may mark the listing",
            reply.contains("X-Dsha-Lan-Reason"));
      } finally {
        stallRelease(backend);
        holders.shutdownNow();
      }
      for (java.util.concurrent.Future<Void> h : held) h.get(15, TimeUnit.SECONDS);
    }
  }

  @Test public void continuousChunkedFeedsCannotPinEveryShortWorker() throws Exception {
    // Reviewer caveat: framing proves nothing and idle timeout cannot stop a
    // continuous flow. 25 endless chunked feeds must not pin the whole short
    // pool: bounded API traffic keeps room while overflow fails closed fast.
    // Counts and statuses only; no names or contents.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("endless-pin")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 103));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 103);
      resolveConnectHost(103);
      int port = LanProxyService.port();
      java.util.List<Socket> feeds = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
      java.util.concurrent.ExecutorService fill =
          java.util.concurrent.Executors.newFixedThreadPool(25, r -> {
            Thread thread = new Thread(r, "lan-fixture-endless");
            thread.setDaemon(true);
            return thread;
          });
      long handoffBefore = refusedCount(503, "PROXY_BUSY", "handoff");
      long requestBefore = refusedCount(503, "PROXY_BUSY", "request");
      // The exact handoff/request split under a submit burst is racy; their
      // sum is forced: every non-inline feed is refused exactly once.
      java.util.List<java.util.concurrent.Future<Void>> held =
          new java.util.ArrayList<>();
      try {
        for (int n = 0; n < 25; n++) {
          held.add(fill.submit(() -> {
            Socket socket = new Socket(CONNECT_HOST, port);
            feeds.add(socket);
            try {
              socket.setSoTimeout(15000);
              socket.getOutputStream().write(("GET /endless HTTP/1.1\r\nHost: "
                  + CONNECT_HOST + ":" + port + "\r\nConnection: keep-alive\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
              socket.getInputStream().readAllBytes();
              return null;
            } catch (IOException done) {
              return null;
            }
          }));
        }
        // Steady state, whichever regime: every feed either holds a bounded
        // inline slot or was refused fast by the stream pool. Nothing drains:
        // the feeds are endless and the backend stays up.
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
          long arrived = backend.endlessArrivals.get();
          long refusedDelta = refusedCount(503, "PROXY_BUSY", "handoff")
              + refusedCount(503, "PROXY_BUSY", "request")
              - handoffBefore
              - requestBefore;
          long queued = dispatchCount("queued");
          boolean saturatedShorts = arrived == 8 && queued == 16 && refusedDelta == 1;
          boolean cappedInline = arrived == 12 && refusedDelta == 13;
          if (saturatedShorts || cappedInline) break;
          Thread.sleep(50);
        }
        // A bounded API request must still be served: short workers reserved.
        String api = raw("GET", "/ordinary-0", "");
        assertTrue("bounded traffic must survive endless feeds, got: "
            + api.substring(0, Math.min(60, api.length())), api.startsWith("HTTP/1.1 200"));
        // Every non-inline feed is refused exactly once, by whichever lane is
        // full first; the inline cap keeps serving bounded traffic regardless.
        assertEquals("every overflow feed must fail closed exactly once",
            handoffBefore + requestBefore + 13,
            refusedCount(503, "PROXY_BUSY", "handoff")
                + refusedCount(503, "PROXY_BUSY", "request"));
      } finally {
        for (Socket socket : new java.util.ArrayList<>(feeds)) {
          try {
            socket.close();
          } catch (IOException ignored) {
          }
        }
        fill.shutdownNow();
      }
      for (java.util.concurrent.Future<Void> h : held) h.get(15, TimeUnit.SECONDS);
    }
  }

  @Test public void shortSaturationRefusesListShapeWithProxyBusy() throws Exception {
    // Fill 8 short workers + 16 queue with slow fixed responses; the 25th
    // concurrent short request must 503 proxy-busy on the request branch.
    // The header alone cannot name the lane; the branch counter pins it here.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("short-fill")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 102));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 102);
      resolveConnectHost(102);
      int port = LanProxyService.port();
      long requestBefore = refusedCount(503, "PROXY_BUSY", "request");
      java.util.concurrent.ExecutorService fill =
          java.util.concurrent.Executors.newFixedThreadPool(24, r -> {
            Thread thread = new Thread(r, "lan-fixture-fill");
            thread.setDaemon(true);
            return thread;
          });
      java.util.List<java.util.concurrent.Future<Void>> held =
          new java.util.ArrayList<>();
      try {
        for (int i = 0; i < 24; i++) {
          final int n = i;
          held.add(fill.submit(() -> {
            try (Socket socket = new Socket(CONNECT_HOST, port)) {
              socket.setSoTimeout(15000);
              socket.getOutputStream().write(("GET /slow-" + n + " HTTP/1.1\r\nHost: "
                  + CONNECT_HOST + ":" + port + "\r\nConnection: close\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
              socket.getInputStream().readAllBytes();
              return null;
            }
          }));
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((backend.slowArrivals.get() < 8 || dispatchCount("queued") < 16)
            && System.nanoTime() < until) Thread.sleep(20);
        assertEquals("short workers must be held", 8, backend.slowArrivals.get());
        assertEquals("short queue must be full", 16L, dispatchCount("queued"));
        String reply = rawPost("/api/directoryPicker/list", "{}");
        assertTrue("the 25th short request must be refused, got: "
            + reply.substring(0, Math.min(60, reply.length())), reply.startsWith("HTTP/1.1 503"));
        assertTrue("the refusal must carry proxy-busy",
            reply.contains("X-Dsha-Lan-Reason: proxy-busy"));
        assertEquals("the refusal belongs to the request branch", requestBefore + 1,
            refusedCount(503, "PROXY_BUSY", "request"));
      } finally {
        stallRelease(backend);
        fill.shutdownNow();
      }
      for (java.util.concurrent.Future<Void> h : held) h.get(15, TimeUnit.SECONDS);
    }
  }

  @Test public void clientCloseDuringBackendSilenceHoldsTicketUntilServerCompletes() throws Exception {
    // Single synthetic tab, no saturation, no extra connections: the SSE gets
    // headers plus the initial event, the backend stays open and silent under
    // the latch, the client closes mid-silence. The old client's ticket must
    // still count while the server side holds it — release is observed only
    // after the latch is released. No fix proposed; behavior pinned as found.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("sse-solo")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 92));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 92);
      resolveConnectHost(92);
      int port = LanProxyService.port();
      long streamBefore = dispatchCount("rejectedStream");
      long busyBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long connsBefore = dispatchCount("connections");
      int refusalLinesBefore = refusalLines().size();
      int backendBefore = backend.requests.size();
      try {
        try (Socket socket = new Socket(CONNECT_HOST, port)) {
          socket.setSoTimeout(5000);
          socket.getOutputStream().write(("GET /stall-solo HTTP/1.1\r\nHost: " + CONNECT_HOST + ":"
              + port + "\r\nAccept: text/event-stream\r\nConnection: keep-alive\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
          HttpProtocol.Head response = HttpProtocol.readHead(socket.getInputStream(), socket,
              HttpProtocol.LAN, HttpProtocol.deadline(5000), false);
          assertEquals(200, response.status);
          assertEquals(1, backend.stallArrivals.get());
          // Initial event proves the stream is live; silence follows.
          byte[] firstEvent = socket.getInputStream().readNBytes(8);
          assertEquals(": open\n\n", new String(firstEvent, StandardCharsets.US_ASCII));
          // Close mid-silence while the backend still holds the latch.
        }
        // Limited window: every sample must still count the old ticket.
        for (int i = 0; i < 10; i++) {
          assertEquals("ticket must still count while the server side holds it",
              connsBefore + 1, dispatchCount("connections"));
          Thread.sleep(100);
        }
      } finally {
        stallRelease(backend);
      }
      // Server side completed: the old client's resources must drain.
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (dispatchCount("connections") != connsBefore && System.nanoTime() < until)
        Thread.sleep(25);
      assertEquals("client connections must drain", connsBefore, dispatchCount("connections"));
      // The listener itself survives the episode and keeps serving.
      assertTrue(raw("GET", "/", "").startsWith("HTTP/1.1 200"));
      assertEquals("no stream refusal may fire", streamBefore, dispatchCount("rejectedStream"));
      assertEquals("no proxy-busy may fire", busyBefore, refusedCount(503, "PROXY_BUSY", "stream"));
      assertEquals("no refusal log may fire", refusalLinesBefore, refusalLines().size());
      assertEquals("only the SSE open plus the probe reached the backend",
          backendBefore + 2, backend.requests.size());
    }
  }

  @Test public void malformedAbsoluteFormFailsBadRequestNotProxyBusy() throws Exception {
    // The 4xx family is separate from saturation: an invalid request line is
    // a 400 bad-request, never a 503, and consumes no dispatch slot.
    android.content.Context ctx = openPolicyContext();
    try (Backend backend = new Backend("bad-request")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 82));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 82);
      resolveConnectHost(82);
      long busyBefore = refusedCount(503, "PROXY_BUSY", "stream");
      long badBefore = refusedCount(400, "BAD_REQUEST", "refusal");
      long streamBefore = dispatchCount("rejectedStream");
      String reply;
      try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
        socket.setSoTimeout(5000);
        socket.getOutputStream().write(("GET http://example.invalid/ HTTP/1.1\r\nHost: "
            + CONNECT_HOST + ":" + LanProxyService.port() + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      }
      assertTrue(reply.startsWith("HTTP/1.1 400"));
      assertTrue(reply.contains("X-Dsha-Lan-Reason: bad-request"));
      assertEquals(badBefore + 1, refusedCount(400, "BAD_REQUEST", "refusal"));
      assertEquals("saturation family must be untouched", busyBefore,
          refusedCount(503, "PROXY_BUSY", "stream"));
      assertEquals(streamBefore, dispatchCount("rejectedStream"));
      assertTrue("logcat must record the 400 distinctly from saturation",
          hasRefusalLine(400, "BAD_REQUEST", "refusal"));
      assertNull(backend.requests.poll(200, TimeUnit.MILLISECONDS));
    }
  }

  @Test public void rememberedDevicePairingSurvivesRestartAndDiesWithPasswordChange() throws Exception {
    android.content.Context ctx = rememberedContext();
    try (Backend backend = new Backend("paired")) {
      assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 40));
      LanProxyService.start(null, ctx, backend.server.getLocalPort(), 40);
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
      while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
      assertTrue(LanProxyService.isBound());
      java.util.List<String> bound = LanProxyService.boundAddresses(40);
      CONNECT_HOST = bound.isEmpty() ? null : bound.get(0);
      assertNotNull(CONNECT_HOST);
      String reply = login(PASSWORD);
      assertTrue(reply.startsWith("HTTP/1.1 303"));
      String pair = pairCookieFrom(reply);
      // Restart generation with a new backend: the pair cookie alone must mint
      // a fresh session cookie, no password prompt.
      try (Backend backend2 = new Backend("paired-restarted")) {
        LanProxyService.stop(40);
        assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 41));
        LanProxyService.start(null, ctx, backend2.server.getLocalPort(), 41);
        until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
        assertTrue(LanProxyService.isBound());
        assertEquals("127.0.0.1:3080 belongs to the backend and is never proxied",
            false, LanProxyService.boundAddresses(41).contains("127.0.0.1"));
        String renewed = pairLogin(pair);
        assertTrue(renewed.startsWith("HTTP/1.1 303"));
        String session = cookieFrom(renewed);
        try (Socket socket = new Socket(CONNECT_HOST, LanProxyService.port())) {
          socket.setSoTimeout(4000);
          socket.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + CONNECT_HOST + ":" + LanProxyService.port()
              + "\r\nConnection: close\r\nCookie: " + session + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
          assertTrue(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8).endsWith("paired-restarted"));
        }
      }
      // A password change revokes every remembered device. Mirror production
      // ConfigStore.setLanPassword (which clears the store key) on the same
      // context, restart, and the old pair cookie must stop working while a
      // fresh password login still works.
      ctx.getSharedPreferences("deepseekharness", android.content.Context.MODE_PRIVATE)
          .edit().putString("lan_paired_devices_v1", "").apply();
      try (Backend backend3 = new Backend("paired-rotated")) {
        LanProxyService.stop(41);
        assertTrue(LanProxyService.setDshAuthCookie(COOKIE, 42));
        LanProxyService.start(null, ctx, backend3.server.getLocalPort(), 42);
        until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!LanProxyService.isBound() && System.nanoTime() < until) Thread.sleep(10);
        assertTrue(LanProxyService.isBound());
        assertTrue(pairLogin(pair).startsWith("HTTP/1.1 401"));
        String relogin = login(PASSWORD);
        assertTrue(relogin.startsWith("HTTP/1.1 303"));
        assertTrue(pairCookieFrom(relogin).contains("."));
      }
    }
  }
}
