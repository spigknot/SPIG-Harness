package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Abas remotas da launcher central: rótulo + endereço normalizado, sem DSH local.
 * Puro, sem Android; a camada fina de SharedPreferences vive na Activity.
 */
public final class RemoteClientTabs {
  /** Seleção da opção local (gate upstream); nunca é endereço remoto. */
  public static final String LOCAL_KEY = "local";

  private static final int MAX_LABEL = 40;

  /** Aba remota nomeada. */
  public record Tab(String label, String url) {}

  private final List<Tab> tabs = new ArrayList<>();
  private String selected = LOCAL_KEY;

  public List<Tab> tabs() {
    return List.copyOf(tabs);
  }

  public String selectedKey() {
    return selected;
  }

  public Tab selectedTab() {
    for (Tab tab : tabs) if (tab.url().equals(selected)) return tab;
    return null;
  }

  /** Adiciona aba; rótulo 1..40 e endereço normalizado, sem duplicar origem. */
  public boolean add(String label, String address) {
    String name = cleanLabel(label);
    String url = RemoteOriginPolicy.normalizeAddress(address);
    if (name == null || url == null || hasUrl(url)) return false;
    tabs.add(new Tab(name, url));
    return true;
  }

  /** Atualiza aba; endereço novo inválido/duplicado não altera nada. */
  public boolean update(int index, String label, String address) {
    if (index < 0 || index >= tabs.size()) return false;
    String name = cleanLabel(label);
    String url = RemoteOriginPolicy.normalizeAddress(address);
    if (name == null || url == null) return false;
    for (int i = 0; i < tabs.size(); i++) {
      if (i != index && tabs.get(i).url().equals(url)) return false;
    }
    String old = tabs.get(index).url();
    tabs.set(index, new Tab(name, url));
    if (selected.equals(old) && !selected.equals(url)) selected = LOCAL_KEY;
    return true;
  }

  /** Remove aba; seleção da removida volta ao local. */
  public boolean remove(int index) {
    if (index < 0 || index >= tabs.size()) return false;
    String old = tabs.remove(index).url();
    if (selected.equals(old)) selected = LOCAL_KEY;
    return true;
  }

  /** Seleciona local ou endereço de aba existente; desconhecido volta ao local. */
  public boolean select(String key) {
    if (LOCAL_KEY.equals(key)) {
      selected = LOCAL_KEY;
      return true;
    }
    if (key != null && hasUrl(key)) {
      selected = key;
      return true;
    }
    selected = LOCAL_KEY;
    return false;
  }

  /** Serializa lista + seleção em texto com escape; sem org.json (stub no teste JVM). */
  public String serialize() {
    StringBuilder out = new StringBuilder();
    out.append("v1\t").append(escape(selected)).append('\n');
    for (Tab tab : tabs) {
      out.append(escape(tab.label())).append('\t').append(tab.url()).append('\n');
    }
    return out.toString();
  }

  /** Restaura; linhas corruptas são ignoradas, seleção desconhecida volta ao local. */
  public void restore(String saved) {
    tabs.clear();
    selected = LOCAL_KEY;
    String pending = null;
    if (saved == null) return;
    for (String line : saved.split("\n", -1)) {
      if (line.isEmpty()) continue;
      String[] parts = line.split("\t", -1);
      if (pending == null && parts.length == 2 && parts[0].equals("v1")) {
        pending = unescape(parts[1]);
        continue;
      }
      if (parts.length != 2) continue;
      String label = unescape(parts[0]);
      String url = parts[1];
      if (cleanLabel(label) == null || RemoteOriginPolicy.normalizeAddress(url) == null) continue;
      String canonical = RemoteOriginPolicy.normalizeAddress(url);
      if (hasUrl(canonical)) continue;
      tabs.add(new Tab(cleanLabel(label), canonical));
    }
    if (pending != null && (LOCAL_KEY.equals(pending) || hasUrl(pending))) selected = pending;
  }

  private boolean hasUrl(String url) {
    for (Tab tab : tabs) if (tab.url().equals(url)) return true;
    return false;
  }

  private static String cleanLabel(String label) {
    if (label == null) return null;
    String name = label.trim();
    if (name.isEmpty() || name.length() > MAX_LABEL) return null;
    return name;
  }

  private static String escape(String value) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\\') out.append("\\\\");
      else if (c == '\t') out.append("\\t");
      else if (c == '\n') out.append("\\n");
      else out.append(c);
    }
    return out.toString();
  }

  private static String unescape(String value) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\\' && i + 1 < value.length()) {
        char next = value.charAt(++i);
        if (next == 't') out.append('\t');
        else if (next == 'n') out.append('\n');
        else if (next == '\\') out.append('\\');
        else {
          out.append('\\').append(next);
        }
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }
}
