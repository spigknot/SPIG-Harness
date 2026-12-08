package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Remota: normalização de endereço, mesma-origem e destino de navegação/download. */
public class RemoteOriginPolicyTest {

  private static final String TAB = "http://192.168.1.50:3080/";
  private static final String TAB_CHAT = "http://192.168.1.50:3080/chat/1";
  private static final String TAB_OTHER_PORT = "http://192.168.1.50:3090/";
  private static final String TAB_HTTPS = "https://192.168.1.50:3080/";
  private static final String TAB_OTHER_HOST = "http://192.168.1.51:3080/";
  private static final String EVIL = "http://10.0.0.9:3080/evil";

  @Test
  public void bareHostGainsHttpAndExplicitPortIsRequired() {
    assertEquals(TAB, RemoteOriginPolicy.normalizeAddress("192.168.1.50:3080"));
    assertEquals(TAB, RemoteOriginPolicy.normalizeAddress("  http://192.168.1.50:3080  "));
    // Sem porta explícita não há aba remota: evita ambiguidade com 80/443 padrão.
    assertNull(RemoteOriginPolicy.normalizeAddress("192.168.1.50"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://192.168.1.50/"));
  }

  @Test
  public void rejectsCredentialsSchemesAndBadPorts() {
    assertNull(RemoteOriginPolicy.normalizeAddress("http://token@192.168.1.50:3080/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("ftp://192.168.1.50:21/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("file:///etc/passwd"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://127.0.0.1.evil:3080/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://192.168.1.50:0/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://192.168.1.50:65536/"));
    assertNull(RemoteOriginPolicy.normalizeAddress(null));
    assertNull(RemoteOriginPolicy.normalizeAddress("   "));
    // Loopback nunca é aba remota: local tem fluxo próprio com cookie de auth.
    assertNull(RemoteOriginPolicy.normalizeAddress("http://127.0.0.1:3080/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://127.0.0.2:3080/"));
    assertNull(RemoteOriginPolicy.normalizeAddress("http://localhost:3080/"));
  }

  @Test
  public void upperCaseSchemeAndHostAreNormalized() {
    assertEquals(TAB, RemoteOriginPolicy.normalizeAddress("HTTP://192.168.1.50:3080/"));
    assertEquals(
        "https://srv.local:3443/", RemoteOriginPolicy.normalizeAddress("https://SRV.LOCAL:3443/"));
  }

  @Test
  public void sameOriginComparesSchemeHostAndEffectivePort() {
    assertTrue(RemoteOriginPolicy.sameOrigin(TAB, TAB_CHAT));
    assertFalse(RemoteOriginPolicy.sameOrigin(TAB, TAB_OTHER_PORT));
    assertFalse(RemoteOriginPolicy.sameOrigin(TAB, TAB_HTTPS));
    assertFalse(RemoteOriginPolicy.sameOrigin(TAB, TAB_OTHER_HOST));
    assertFalse(RemoteOriginPolicy.sameOrigin(TAB, null));
    assertFalse(RemoteOriginPolicy.sameOrigin(null, TAB));
  }

  @Test
  public void navigationOutsideOriginGoesToExternalBrowser() {
    assertEquals(
        RemoteOriginPolicy.Destination.INTERNAL,
        RemoteOriginPolicy.navigationAction(TAB, TAB_CHAT));
    assertEquals(
        RemoteOriginPolicy.Destination.EXTERNAL,
        RemoteOriginPolicy.navigationAction(TAB, TAB_OTHER_PORT));
    assertEquals(
        RemoteOriginPolicy.Destination.EXTERNAL,
        RemoteOriginPolicy.navigationAction(TAB, "https://example.org/"));
    // Esquema não-http nunca navega dentro da aba.
    assertEquals(
        RemoteOriginPolicy.Destination.BLOCKED,
        RemoteOriginPolicy.navigationAction(TAB, "intent://x#Intent;y"));
    assertEquals(
        RemoteOriginPolicy.Destination.BLOCKED, RemoteOriginPolicy.navigationAction(TAB, null));
  }

  @Test
  public void downloadRequiresSameOriginHttp() {
    assertTrue(RemoteOriginPolicy.downloadAllowed(TAB, TAB + "api/export?x=1"));
    assertFalse(RemoteOriginPolicy.downloadAllowed(TAB, TAB_OTHER_PORT + "api/export"));
    assertFalse(RemoteOriginPolicy.downloadAllowed(TAB, "blob:" + TAB + "u"));
    assertFalse(RemoteOriginPolicy.downloadAllowed(TAB, "data:text/plain,a"));
  }

  @Test
  public void pageDownloadCoversSameOriginBlobAndData() {
    assertTrue(RemoteOriginPolicy.pageDownload(TAB, TAB + "f.zip"));
    assertTrue(RemoteOriginPolicy.pageDownload(TAB, "blob:" + TAB + "u"));
    assertTrue(RemoteOriginPolicy.pageDownload(TAB, "data:text/plain,a"));
    assertFalse(RemoteOriginPolicy.pageDownload(TAB, "http://outro:3080/f.zip"));
    assertFalse(RemoteOriginPolicy.pageDownload(TAB, "blob:http://outro:3080/u"));
  }

  @Test
  public void cookieScopeNeverCrossesOrigins() {
    // A mesma origem compartilha; origens distintas nunca transferem credencial.
    assertTrue(RemoteOriginPolicy.cookieTransferAllowed(TAB + "a", TAB + "b"));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed(TAB, TAB_OTHER_HOST));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed(TAB, "http://127.0.0.1:3080/"));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed(null, TAB));
  }

  @Test
  public void loopbackScopeIsLocalOnly() {
    assertTrue(RemoteOriginPolicy.isLoopbackService("http://127.0.0.1:3080/?token=s"));
    assertFalse(RemoteOriginPolicy.isLoopbackService(TAB));
    assertFalse(RemoteOriginPolicy.isLoopbackService(null));
  }

  @Test
  public void redirectResolvesAgainstCurrentUrl() {
    String api = TAB + "api/x";
    String chat42 = TAB + "chat/42";
    assertEquals(chat42, RemoteOriginPolicy.resolveRedirect(api, "/chat/42"));
    assertEquals(chat42, RemoteOriginPolicy.resolveRedirect(api, chat42));
    // Salto para outra origem resolve (quem barra é o downloadAllowed no hop).
    assertEquals(EVIL, RemoteOriginPolicy.resolveRedirect(api, EVIL));
    assertFalse(
        RemoteOriginPolicy.downloadAllowed(TAB, RemoteOriginPolicy.resolveRedirect(api, EVIL)));
    assertNull(RemoteOriginPolicy.resolveRedirect(api, null));
    assertNull(RemoteOriginPolicy.resolveRedirect(api, "   "));
    assertNull(RemoteOriginPolicy.resolveRedirect("not-a-url", "/chat"));
  }

  @Test
  public void pickerRejectsOwnProviderAndNonContent() {
    String own = "com.deepseekharness.app.updates";
    assertEquals(
        "content://media/pick/1",
        RemoteOriginPolicy.externalContentUri("content://media/pick/1", own));
    // URI do próprio provider do app nunca volta à página remota.
    assertNull(RemoteOriginPolicy.externalContentUri("content://" + own + "/x", own));
    assertNull(RemoteOriginPolicy.externalContentUri("file:///sdcard/x.apk", own));
    assertNull(RemoteOriginPolicy.externalContentUri(null, own));
    assertNull(RemoteOriginPolicy.externalContentUri("content://", own));
  }

  @Test
  public void pickerRejectsEveryOwnProviderAuthority() {
    java.util.List<String> own =
        java.util.Arrays.asList(
            "com.deepseekharness.app.updates",
            "com.deepseekharness.app.documents",
            "com.deepseekharness.app.shizuku");
    // Todos os providers do app, inclusive com flavor via coleção do chamador.
    for (String authority : own) {
      assertNull(RemoteOriginPolicy.externalContentUri("content://" + authority + "/x", own));
    }
    // userId@ disfarçado nunca entra.
    assertNull(
        RemoteOriginPolicy.externalContentUri(
            "content://0@com.deepseekharness.app.updates/x", own));
    assertNull(RemoteOriginPolicy.externalContentUri("content://10@media/pick/1", own));
    // Autoridade alheia passa.
    assertEquals(
        "content://media/pick/1",
        RemoteOriginPolicy.externalContentUri("content://media/pick/1", own));
    assertEquals(
        "content://com.android.providers.media.documents/x",
        RemoteOriginPolicy.externalContentUri(
            "content://com.android.providers.media.documents/x", own));
  }

  @Test
  public void legacyOverloadWithoutGestureNeverOpensExternal() {
    // Overload legado (String, sem gesto): só a mesma origem navega; resto bloqueia.
    assertFalse(RemoteOriginPolicy.legacyNavigationBlocked(TAB, TAB_CHAT));
    assertTrue(RemoteOriginPolicy.legacyNavigationBlocked(TAB, TAB_OTHER_PORT));
    assertTrue(RemoteOriginPolicy.legacyNavigationBlocked(TAB, "https://example.org/"));
    assertTrue(RemoteOriginPolicy.legacyNavigationBlocked(TAB, "intent://x#Intent;y"));
    assertTrue(RemoteOriginPolicy.legacyNavigationBlocked(TAB, null));
  }
}
