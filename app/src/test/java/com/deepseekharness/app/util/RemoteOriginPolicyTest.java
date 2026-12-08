package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Remota: normalização de endereço, mesma-origem e destino de navegação/download. */
public class RemoteOriginPolicyTest {

  @Test
  public void bareHostGainsHttpAndExplicitPortIsRequired() {
    assertEquals("http://192.168.1.50:3080/", RemoteOriginPolicy.normalizeAddress("192.168.1.50:3080"));
    assertEquals("http://192.168.1.50:3080/", RemoteOriginPolicy.normalizeAddress("  http://192.168.1.50:3080  "));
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
    assertEquals("http://192.168.1.50:3080/", RemoteOriginPolicy.normalizeAddress("HTTP://192.168.1.50:3080/"));
    assertEquals("https://srv.local:3443/", RemoteOriginPolicy.normalizeAddress("https://SRV.LOCAL:3443/"));
  }

  @Test
  public void sameOriginComparesSchemeHostAndEffectivePort() {
    assertTrue(RemoteOriginPolicy.sameOrigin("http://192.168.1.50:3080/", "http://192.168.1.50:3080/chat/1"));
    assertFalse(RemoteOriginPolicy.sameOrigin("http://192.168.1.50:3080/", "http://192.168.1.50:3090/"));
    assertFalse(RemoteOriginPolicy.sameOrigin("http://192.168.1.50:3080/", "https://192.168.1.50:3080/"));
    assertFalse(RemoteOriginPolicy.sameOrigin("http://192.168.1.50:3080/", "http://192.168.1.51:3080/"));
    assertFalse(RemoteOriginPolicy.sameOrigin("http://192.168.1.50:3080/", null));
    assertFalse(RemoteOriginPolicy.sameOrigin(null, "http://192.168.1.50:3080/"));
  }

  @Test
  public void navigationOutsideOriginGoesToExternalBrowser() {
    assertEquals(
        RemoteOriginPolicy.Destination.INTERNAL,
        RemoteOriginPolicy.navigationAction("http://192.168.1.50:3080/", "http://192.168.1.50:3080/chat/1"));
    assertEquals(
        RemoteOriginPolicy.Destination.EXTERNAL,
        RemoteOriginPolicy.navigationAction("http://192.168.1.50:3080/", "http://192.168.1.50:3090/"));
    assertEquals(
        RemoteOriginPolicy.Destination.EXTERNAL,
        RemoteOriginPolicy.navigationAction("http://192.168.1.50:3080/", "https://example.org/"));
    // Esquema não-http nunca navega dentro da aba.
    assertEquals(
        RemoteOriginPolicy.Destination.BLOCKED,
        RemoteOriginPolicy.navigationAction("http://192.168.1.50:3080/", "intent://x#Intent;y"));
    assertEquals(
        RemoteOriginPolicy.Destination.BLOCKED,
        RemoteOriginPolicy.navigationAction("http://192.168.1.50:3080/", null));
  }

  @Test
  public void downloadRequiresSameOriginHttp() {
    assertTrue(RemoteOriginPolicy.downloadAllowed("http://192.168.1.50:3080/", "http://192.168.1.50:3080/api/export?x=1"));
    assertFalse(RemoteOriginPolicy.downloadAllowed("http://192.168.1.50:3080/", "http://192.168.1.50:3090/api/export"));
    assertFalse(RemoteOriginPolicy.downloadAllowed("http://192.168.1.50:3080/", "blob:http://192.168.1.50:3080/u"));
    assertFalse(RemoteOriginPolicy.downloadAllowed("http://192.168.1.50:3080/", "data:text/plain,a"));
  }

  @Test
  public void pageDownloadCoversSameOriginBlobAndData() {
    assertTrue(RemoteOriginPolicy.pageDownload("http://192.168.1.50:3080/", "http://192.168.1.50:3080/f.zip"));
    assertTrue(RemoteOriginPolicy.pageDownload("http://192.168.1.50:3080/", "blob:http://192.168.1.50:3080/u"));
    assertTrue(RemoteOriginPolicy.pageDownload("http://192.168.1.50:3080/", "data:text/plain,a"));
    assertFalse(RemoteOriginPolicy.pageDownload("http://192.168.1.50:3080/", "http://outro:3080/f.zip"));
    assertFalse(RemoteOriginPolicy.pageDownload("http://192.168.1.50:3080/", "blob:http://outro:3080/u"));
  }

  @Test
  public void cookieScopeNeverCrossesOrigins() {
    // A mesma origem compartilha; origens distintas nunca transferem credencial.
    assertTrue(RemoteOriginPolicy.cookieTransferAllowed("http://192.168.1.50:3080/a", "http://192.168.1.50:3080/b"));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed("http://192.168.1.50:3080/", "http://192.168.1.51:3080/"));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed("http://192.168.1.50:3080/", "http://127.0.0.1:3080/"));
    assertFalse(RemoteOriginPolicy.cookieTransferAllowed(null, "http://192.168.1.50:3080/"));
  }

  @Test
  public void loopbackScopeIsLocalOnly() {
    assertTrue(RemoteOriginPolicy.isLoopbackService("http://127.0.0.1:3080/?token=s"));
    assertFalse(RemoteOriginPolicy.isLoopbackService("http://192.168.1.50:3080/"));
    assertFalse(RemoteOriginPolicy.isLoopbackService(null));
  }

  @Test
  public void redirectResolvesAgainstCurrentUrl() {
    assertEquals(
        "http://192.168.1.50:3080/chat/42",
        RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", "/chat/42"));
    assertEquals(
        "http://192.168.1.50:3080/chat/42",
        RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", "http://192.168.1.50:3080/chat/42"));
    // Salto para outra origem resolve (quem barra é o downloadAllowed no hop).
    assertEquals(
        "http://10.0.0.9:3080/evil",
        RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", "http://10.0.0.9:3080/evil"));
    assertFalse(
        RemoteOriginPolicy.downloadAllowed(
            "http://192.168.1.50:3080/",
            RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", "http://10.0.0.9:3080/evil")));
    assertNull(RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", null));
    assertNull(RemoteOriginPolicy.resolveRedirect("http://192.168.1.50:3080/api/x", "   "));
    assertNull(RemoteOriginPolicy.resolveRedirect("not-a-url", "/chat"));
  }
}
