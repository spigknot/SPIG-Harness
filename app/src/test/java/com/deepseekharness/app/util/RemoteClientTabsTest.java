package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

/** Abas remotas: rótulo+endereço validados, persistência com escape e seleção com retorno. */
public class RemoteClientTabsTest {

  @Test
  public void addValidatesLabelAndAddress() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    assertTrue(tabs.add("Casa", "192.168.1.50:3080"));
    assertEquals("Casa", tabs.tabs().get(0).label());
    assertEquals("http://192.168.1.50:3080/", tabs.tabs().get(0).url());
    assertFalse(tabs.add("", "192.168.1.51:3080"));
    assertFalse(tabs.add("   ", "192.168.1.51:3080"));
    assertFalse(tabs.add("Loop", "http://127.0.0.1:3080/"));
    assertFalse(tabs.add("SemPorta", "192.168.1.51"));
    assertEquals(1, tabs.tabs().size());
  }

  @Test
  public void longLabelIsRejected() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    String label41 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    assertEquals(41, label41.length());
    assertFalse(tabs.add(label41, "192.168.1.50:3080"));
    assertTrue(tabs.add(label41.substring(0, 40), "192.168.1.50:3080"));
  }

  @Test
  public void updateKeepsPositionAndRejectsBadAddress() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.add("A", "192.168.1.50:3080");
    tabs.add("B", "192.168.1.51:3080");
    assertTrue(tabs.update(0, "Casa", "192.168.1.60:8080"));
    assertEquals("http://192.168.1.60:8080/", tabs.tabs().get(0).url());
    assertFalse(tabs.update(0, "Casa", "sem-porta"));
    assertEquals("http://192.168.1.60:8080/", tabs.tabs().get(0).url());
    assertFalse(tabs.update(9, "X", "192.168.1.70:3080"));
  }

  @Test
  public void removeFallsBackSelectionToLocal() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.add("A", "192.168.1.50:3080");
    tabs.add("B", "192.168.1.51:3080");
    tabs.select("http://192.168.1.51:3080/");
    tabs.remove(1);
    assertEquals(RemoteClientTabs.LOCAL_KEY, tabs.selectedKey());
  }

  @Test
  public void unknownSavedSelectionFallsBackToLocal() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.add("A", "192.168.1.50:3080");
    assertFalse(tabs.select("http://10.9.9.9:3080/"));
    assertEquals(RemoteClientTabs.LOCAL_KEY, tabs.selectedKey());
    assertTrue(tabs.select("http://192.168.1.50:3080/"));
    assertEquals("http://192.168.1.50:3080/", tabs.selectedKey());
    assertTrue(tabs.select(RemoteClientTabs.LOCAL_KEY));
  }

  @Test
  public void serializeRoundTripWithEscapes() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.add("A\\B\tC\nD", "192.168.1.50:3080");
    tabs.add("B", "https://srv.local:3443/");
    tabs.select("https://srv.local:3443/");
    String saved = tabs.serialize();
    RemoteClientTabs restored = new RemoteClientTabs();
    restored.restore(saved);
    assertEquals(2, restored.tabs().size());
    assertEquals("A\\B\tC\nD", restored.tabs().get(0).label());
    assertEquals("http://192.168.1.50:3080/", restored.tabs().get(0).url());
    assertEquals("https://srv.local:3443/", restored.selectedKey());
  }

  @Test
  public void restoreIgnoresCorruptLinesAndKeepsValid() {
    RemoteClientTabs restored = new RemoteClientTabs();
    String saved =
        "Aba Ok\thttp://192.168.1.50:3080/\nlixo-sem-separador\n\t\nOk2\thttps://srv.local:3443/\n";
    restored.restore(saved);
    List<RemoteClientTabs.Tab> list = restored.tabs();
    assertEquals(2, list.size());
    assertEquals("Aba Ok", list.get(0).label());
    assertEquals("Ok2", list.get(1).label());
  }

  @Test
  public void restoreEmptyYieldsNoTabsAndLocalSelection() {
    RemoteClientTabs restored = new RemoteClientTabs();
    restored.restore(null);
    assertTrue(restored.tabs().isEmpty());
    assertEquals(RemoteClientTabs.LOCAL_KEY, restored.selectedKey());
    restored.restore("   ");
    assertEquals(RemoteClientTabs.LOCAL_KEY, restored.selectedKey());
  }

  @Test
  public void duplicateAddressIsRejected() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    assertTrue(tabs.add("A", "192.168.1.50:3080"));
    assertFalse(tabs.add("A2", "http://192.168.1.50:3080/"));
    assertTrue(tabs.add("B", "192.168.1.51:3080"));
    assertFalse(tabs.update(1, "B", "http://192.168.1.50:3080/"));
  }

  @Test
  public void selectionSurvivesAddressChangeOnlyByReselect() {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.add("A", "192.168.1.50:3080");
    tabs.select("http://192.168.1.50:3080/");
    // Trocar o endereço invalida a seleção antiga: volta ao local, sem adivinhar.
    tabs.update(0, "A", "192.168.1.60:3080");
    assertEquals(RemoteClientTabs.LOCAL_KEY, tabs.selectedKey());
    assertNull(tabs.selectedTab());
  }
}
