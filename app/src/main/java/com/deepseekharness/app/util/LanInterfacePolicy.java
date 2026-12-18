package com.deepseekharness.app.util;

/**
 * Resolve the effective serving mode per discovered interface. Interfaces
 * that appear later and have no saved exception inherit the global policy —
 * including open, which is only ever set expressly. Ambiguous input fails
 * closed: blank addresses, null entries and null modes never bind.
 */
public final class LanInterfacePolicy {
  private LanInterfacePolicy() {}

  /** One bindable address with the interface that owns it and its effective mode. */
  public record Binding(String ip, String ifName, LanMode mode) {}

  /**
   * Parse a persisted exception map ({@code name=mode} lines). Malformed lines
   * are skipped; an unknown mode denies that interface instead of inheriting
   * a possibly permissive global.
   */
  /**
   * Parse operator-configured hostnames per interface: lines of
   * {@code ifname=name1,name2}. Names are normalized strictly
   * (see LanRequestOrigin); invalid entries are dropped, never resolved.
   * Missing interfaces simply have no entry.
   */
  public static java.util.Map<String, java.util.List<String>> parseHostnames(String raw) {
    java.util.Map<String, java.util.List<String>> out = new java.util.LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) return out;
    for (String line : raw.split("\n")) {
      int eq = line.indexOf('=');
      if (eq <= 0) continue;
      String name = line.substring(0, eq).trim();
      if (name.isEmpty()
          || name.indexOf(' ') >= 0
          || name.indexOf('=') >= 0
          || name.indexOf('\n') >= 0) continue;
      java.util.List<String> hosts = new java.util.ArrayList<>();
      for (String part : line.substring(eq + 1).split(",")) {
        String normalized =
            com.deepseekharness.app.LanRequestOrigin.normalizeHostname(part.trim());
        if (normalized != null && !hosts.contains(normalized)) hosts.add(normalized);
      }
      if (!hosts.isEmpty()) out.put(name, java.util.Collections.unmodifiableList(hosts));
    }
    return out;
  }

  /** Serialize back to the persisted form. */
  public static String serializeHostnames(java.util.Map<String, java.util.List<String>> map) {
    StringBuilder out = new StringBuilder();
    if (map == null) return "";
    for (java.util.Map.Entry<String, java.util.List<String>> entry : map.entrySet()) {
      if (entry.getKey() == null || entry.getValue() == null) continue;
      String name = entry.getKey().trim();
      if (name.isEmpty()
          || name.indexOf(' ') >= 0
          || name.indexOf('=') >= 0
          || name.indexOf('\n') >= 0) continue;
      java.util.List<String> hosts = new java.util.ArrayList<>();
      for (String host : entry.getValue()) {
        String normalized =
            com.deepseekharness.app.LanRequestOrigin.normalizeHostname(
                host == null ? null : host.trim());
        if (normalized != null && !hosts.contains(normalized)) hosts.add(normalized);
      }
      if (hosts.isEmpty()) continue;
      if (out.length() > 0) out.append('\n');
      out.append(name).append('=').append(String.join(",", hosts));
    }
    return out.toString();
  }

  public static java.util.Map<String, LanMode> parseExceptions(String raw) {
    java.util.Map<String, LanMode> modes = new java.util.LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) return modes;
    for (String line : raw.split("\n")) {
      int eq = line.indexOf('=');
      if (eq <= 0) continue;
      String name = line.substring(0, eq).trim();
      String value = line.substring(eq + 1).trim();
      if (name.isEmpty()
          || name.indexOf(' ') >= 0
          || name.indexOf('=') >= 0
          || value.isEmpty()) continue;
      modes.put(name, LanMode.parseException(value));
    }
    return modes;
  }

  /** Serialize back to the persisted form. */
  public static String serializeExceptions(java.util.Map<String, LanMode> modes) {
    StringBuilder out = new StringBuilder();
    if (modes == null) return "";
    for (java.util.Map.Entry<String, LanMode> entry : modes.entrySet()) {
      if (entry.getKey() == null || entry.getValue() == null) continue;
      String name = entry.getKey().trim();
      if (name.isEmpty()
          || name.indexOf(' ') >= 0
          || name.indexOf('=') >= 0
          || name.indexOf('\n') >= 0) continue;
      if (out.length() > 0) out.append('\n');
      out.append(name).append('=').append(entry.getValue().name().toLowerCase(java.util.Locale.ROOT));
    }
    return out.toString();
  }

  public static java.util.List<Binding> resolve(
      java.util.List<LanAddressPolicy.Candidate> usable,
      LanMode global,
      java.util.Map<String, LanMode> exceptions) {
    java.util.List<Binding> out = new java.util.ArrayList<>();
    if (usable == null) return out;
    java.util.Set<String> seen = new java.util.HashSet<>();
    for (LanAddressPolicy.Candidate candidate : usable) {
      if (candidate == null || candidate.address() == null) continue;
      String ip = candidate.address().trim();
      if (ip.isEmpty() || !seen.add(ip)) continue;
      String name = candidate.interfaceName() == null ? "" : candidate.interfaceName().trim();
      LanMode mode = exceptions == null ? LanMode.INHERIT : exceptions.get(name);
      if (mode == null) mode = LanMode.INHERIT;
      mode = mode.resolve(global);
      if (mode == LanMode.OFF) continue;
      out.add(new Binding(ip, name, mode));
    }
    return out;
  }

  /**
   * Whether serving under this policy needs a configured password: the global
   * policy is password-gated, or some explicit per-interface exception demands
   * a password. INHERIT follows the global; OFF never serves. A null global is
   * treated as password-gated (fail closed).
   */
  public static boolean requiresPassword(
      LanMode global, java.util.Map<String, LanMode> exceptions) {
    LanMode effective = global == null ? LanMode.PASSWORD : global;
    if (effective == LanMode.PASSWORD) return true;
    if (exceptions != null) {
      for (LanMode mode : exceptions.values()) {
        if (mode != null && mode.resolve(effective) == LanMode.PASSWORD) return true;
      }
    }
    return false;
  }

  /** Rebind diff: which desired bindings are kept, which held addresses are gone, which are fresh. */
  public record Rebind(
      java.util.List<Binding> keep, java.util.List<String> gone, java.util.List<Binding> fresh) {}

  public static Rebind diff(
      java.util.List<Binding> desired, java.util.Collection<String> bound) {
    return compare(desired, bound, null);
  }

  /** 定期补查失败时保持原状；已确认网络变更后沿用原有的失败关闭策略。 */
  public static Rebind reconcile(
      LanAddressPolicy.Discovery discovery,
      LanMode global,
      java.util.Map<String, LanMode> exceptions,
      java.util.Map<String, Binding> current,
      boolean retry) {
    if (retry && discovery.failure() != LanAddressPolicy.Failure.NONE) return null;
    return diffBindings(resolve(discovery.entries(), global, exceptions), current);
  }

  /** 相同 IP 更换接口或模式时必须先撤销旧策略，再按新策略绑定。 */
  public static Rebind diffBindings(
      java.util.List<Binding> desired, java.util.Map<String, Binding> current) {
    return compare(desired, current.keySet(), current);
  }

  private static Rebind compare(
      java.util.List<Binding> desired,
      java.util.Collection<String> bound,
      java.util.Map<String, Binding> current) {
    java.util.List<Binding> keep = new java.util.ArrayList<>();
    java.util.List<Binding> fresh = new java.util.ArrayList<>();
    java.util.Set<String> held = new java.util.HashSet<>();
    if (bound != null) held.addAll(bound);
    if (desired != null) {
      for (Binding binding : desired) {
        if (binding == null || binding.ip() == null) continue;
        if (held.contains(binding.ip())
            && (current == null || binding.equals(current.get(binding.ip())))) {
          keep.add(binding);
          held.remove(binding.ip());
        } else fresh.add(binding);
      }
    }
    java.util.List<String> gone = new java.util.ArrayList<>(held);
    java.util.Collections.sort(gone);
    return new Rebind(
        java.util.Collections.unmodifiableList(keep),
        java.util.Collections.unmodifiableList(gone),
        java.util.Collections.unmodifiableList(fresh));
  }
}
