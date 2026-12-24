package com.deepseekharness.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Looper;
import com.deepseekharness.app.util.Constants;
import com.deepseekharness.app.util.UiText;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSigningInfo;

/**
 * SPIG-Harness sem canal (spigknot/SPIG-Harness)：nenhuma verificação toca a rede e o usuário é informado.
 * Comportamento real via DI (Transport injetado)；override null preserva o FEED upstream.
 */
@RunWith(UpdateEngineNoChannelTest.NoApkRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = Application.class)
@LooperMode(LooperMode.Mode.PAUSED)
public final class UpdateEngineNoChannelTest {
  public static final class NoApkRunner extends RobolectricTestRunner {
    public NoApkRunner(Class<?> type) throws org.junit.runners.model.InitializationError {
      super(type);
    }

    @Override
    protected java.util.Properties getBuildSystemApiProperties() {
      return new java.util.Properties();
    }
  }

  private Application app;
  private String signer;

  @Before
  public void prepareIdentity() throws Exception {
    app = RuntimeEnvironment.getApplication();
    app.getSharedPreferences("dsha-updates", 0)
        .edit()
        .clear()
        .putString("channel", "preview")
        .commit();
    Signature signature = new Signature("01020304");
    PackageInfo installed = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
    installed.signingInfo = Shadow.newInstanceOf(SigningInfo.class);
    Shadow.<ShadowSigningInfo>extract(installed.signingInfo)
        .setSignatures(new Signature[] {signature});
    Shadow.<org.robolectric.shadows.ShadowPackageManager>extract(app.getPackageManager())
        .installPackage(installed);
    StringBuilder hex = new StringBuilder();
    for (byte value : MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()))
      hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
    signer = hex.toString();
    UiText.setLanguage("zh");
  }

  @After
  public void resetLanguage() {
    UiText.setLanguage("zh");
  }

  private String feed(String releases) {
    return "{\"schemaVersion\":1,\"packageName\":\""
        + app.getPackageName()
        + "\",\"certificateSha256\":\""
        + signer
        + "\",\"releases\":"
        + releases
        + "}";
  }

  private UpdateRepository.State check(UpdateEngine engine) throws Exception {
    engine.check();
    assertEquals(UpdateRepository.Stage.CHECKING, engine.state().getValue().stage);
    return awaitIdle(engine);
  }

  private UpdateRepository.State awaitIdle(UpdateEngine engine) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (engine.state().getValue().busy && System.nanoTime() < deadline) {
      Shadow.<org.robolectric.shadows.ShadowLooper>extract(Looper.getMainLooper()).idle();
      Thread.sleep(5);
    }
    UpdateRepository.State done = engine.state().getValue();
    assertFalse("update check must finish", done.busy);
    assertEquals(UpdateRepository.Stage.IDLE, done.stage);
    return done;
  }

  @Test
  public void manualCheckWithoutChannelOpensNoConnectionAndPointsToFork() throws Exception {
    CountingTransport source = new CountingTransport(200, feed("[]"));
    UpdateEngine engine = new UpdateEngine(app, source);
    engine.setFeedOverride(UpdateEngine.NO_FEED);
    UpdateRepository.State done = check(engine);
    assertEquals(0, source.opened.get());
    assertNull(done.release);
    assertTrue(done.message.contains("更新通道"));
    assertTrue(done.message.contains(Constants.REPOSITORY_URL));
  }

  @Test
  public void startupCheckWithoutChannelIsSilentAndOffline() throws Exception {
    CountingTransport source = new CountingTransport(200, feed("[]"));
    UpdateEngine engine = new UpdateEngine(app, source);
    engine.setFeedOverride(UpdateEngine.NO_FEED);
    engine.checkOnStartup(true);
    UpdateRepository.State done = awaitIdle(engine);
    assertEquals(0, source.opened.get());
    assertNull(engine.startupNotice());
    assertNull(done.release);
  }

  @Test
  public void disablingChannelDropsCandidateSavedByAnOlderBuild() throws Exception {
    String release =
        "{\"code\":999999,\"version\":\"9.9.9\",\"channel\":\"stable\",\"flavor\":\"standard\","
            + "\"minSdk\":30,\"abi\":\"arm64-v8a\",\"url\":\"https://dsha.cc/downloads/a.apk\","
            + "\"sha256\":\""
            + "a".repeat(64)
            + "\",\"bytes\":1024,\"notes\":\"\",\"pageUrl\":\"https://dsha.cc/download/\","
            + "\"checkedChannel\":\"preview\"}";
    app.getSharedPreferences("dsha-updates", 0)
        .edit()
        .putString("task", release)
        .putString("phase", "downloading")
        .commit();
    CountingTransport source = new CountingTransport(200, feed("[]"));
    UpdateEngine engine = new UpdateEngine(app, source);
    assertTrue("o cenário precisa restaurar o candidato", engine.shouldResume());
    engine.disableChannel();
    assertFalse(engine.hasTask());
    assertFalse(engine.shouldResume());
    engine.download();
    assertNull(engine.state().getValue().release);
    assertEquals(0, source.opened.get());
  }

  @Test
  public void nullOverrideKeepsUpstreamFeedUntouched() throws Exception {
    CountingTransport source = new CountingTransport(404, feed("[]"));
    UpdateEngine engine = new UpdateEngine(app, source);
    engine.setFeedOverride(null);
    UpdateRepository.State done = check(engine);
    assertEquals(1, source.opened.get());
    assertEquals(UpdateEngine.FEED, source.lastTarget);
    assertNull(done.release);
    assertEquals("暂无可用更新", done.message);
  }

  @Test
  public void overrideFeedIsUsedWhenPresent() throws Exception {
    String forkFeed = "https://example.invalid/fork-updates.json";
    CountingTransport source = new CountingTransport(404, feed("[]"));
    UpdateEngine engine = new UpdateEngine(app, source);
    engine.setFeedOverride(forkFeed);
    UpdateRepository.State done = check(engine);
    assertEquals(forkFeed, source.lastTarget);
    assertEquals("暂无可用更新", done.message);
  }

  private static final class CountingTransport implements UpdateEngine.Transport {
    final java.util.concurrent.atomic.AtomicInteger opened =
        new java.util.concurrent.atomic.AtomicInteger();
    volatile String lastTarget;
    final int status;
    final String body;

    CountingTransport(int status, String body) {
      this.status = status;
      this.body = body;
    }

    @Override
    public HttpURLConnection open(String target, long offset) throws Exception {
      opened.incrementAndGet();
      lastTarget = target;
      return new StatusConnection(target, status, body);
    }
  }

  private static final class StatusConnection extends HttpURLConnection {
    private final int status;
    private final byte[] body;

    StatusConnection(String target, int status, String body) throws Exception {
      super(new URL(target));
      this.status = status;
      this.body = body.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public int getResponseCode() {
      return status;
    }

    @Override
    public InputStream getInputStream() {
      return new ByteArrayInputStream(body);
    }

    @Override
    public void disconnect() {}

    @Override
    public boolean usingProxy() {
      return false;
    }

    @Override
    public void connect() {}
  }
}
