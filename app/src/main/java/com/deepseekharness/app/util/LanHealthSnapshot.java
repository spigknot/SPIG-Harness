package com.deepseekharness.app.util;

/**
 * Read-only LAN serving diagnosis: what the enumerator saw, what the policy
 * wants, and what the listener actually holds — without credentials, tokens,
 * passwords or numeric addresses. Interface names and counts only, so the
 * snapshot is safe for on-screen display and exportable logs.
 *
 * <p>It distinguishes, without assuming a cause: enumeration unavailable,
 * zero usable candidates, interfaces switched OFF by exception, wanted
 * addresses refused/busy at bind time, and fully confirmed listening.
 */
public final class LanHealthSnapshot {
  private LanHealthSnapshot() {}

  public enum State {
    ENUM_UNAVAILABLE,
    NO_CANDIDATES,
    ALL_OFF,
    PARTIAL,
    OK
  }

  public enum ItemState {
    HELD,
    OFF,
    REFUSED
  }

  /** One interface in scope: name only, never its addresses. */
  public record Item(String ifName, ItemState state) {}

  public record Snapshot(
      State state,
      int wanted,
      int held,
      java.util.List<String> offNames,
      java.util.List<String> refusedNames,
      java.util.List<Item> items) {}

  /**
   * @param discovery live enumeration result (may carry a failure).
   * @param global global serving policy used for the resolution.
   * @param exceptions per-interface exceptions used for the resolution.
   * @param heldIps numeric addresses the listener currently holds.
   */
  public static Snapshot capture(
      LanAddressPolicy.Discovery discovery,
      LanMode global,
      java.util.Map<String, LanMode> exceptions,
      java.util.Collection<String> heldIps) {
    java.util.Set<String> held = new java.util.HashSet<>();
    if (heldIps != null) held.addAll(heldIps);
    if (discovery == null || discovery.failure() != LanAddressPolicy.Failure.NONE)
      return new Snapshot(
          State.ENUM_UNAVAILABLE,
          0,
          held.size(),
          java.util.List.of(),
          java.util.List.of(),
          java.util.List.of());
    java.util.List<LanInterfacePolicy.Binding> desired =
        LanInterfacePolicy.resolve(discovery.entries(), global, exceptions);
    java.util.Set<String> wantedIps = new java.util.HashSet<>();
    java.util.Map<String, String> ipToName = new java.util.HashMap<>();
    for (LanInterfacePolicy.Binding binding : desired) {
      if (binding == null || binding.ip() == null) continue;
      wantedIps.add(binding.ip());
      ipToName.putIfAbsent(binding.ip(), binding.ifName());
    }
    // Effective mode per live entry, same rule as resolve(): exception or
    // global, INHERIT following the global. Anything resolving to OFF is
    // an explicit operator choice, never a failure.
    java.util.Set<String> offNames = new java.util.TreeSet<>();
    for (LanAddressPolicy.Candidate candidate : discovery.entries()) {
      if (candidate == null || candidate.interfaceName() == null) continue;
      String name = candidate.interfaceName().trim();
      LanMode mode = exceptions == null ? LanMode.INHERIT : exceptions.get(name);
      if (mode == null) mode = LanMode.INHERIT;
      if (mode.resolve(global) == LanMode.OFF) offNames.add(name);
    }
    java.util.List<String> refusedNames = new java.util.ArrayList<>();
    java.util.List<Item> items = new java.util.ArrayList<>();
    java.util.Set<String> seenNames = new java.util.HashSet<>();
    for (LanInterfacePolicy.Binding binding : desired) {
      if (binding == null || binding.ip() == null) continue;
      String name = binding.ifName() == null ? "" : binding.ifName();
      if (held.contains(binding.ip())) {
        if (seenNames.add("H" + name)) items.add(new Item(name, ItemState.HELD));
      } else {
        if (!refusedNames.contains(name)) refusedNames.add(name);
        if (seenNames.add("R" + name)) items.add(new Item(name, ItemState.REFUSED));
      }
    }
    for (String name : offNames) {
      if (seenNames.add("O" + name)) items.add(new Item(name, ItemState.OFF));
    }
    java.util.Collections.sort(refusedNames);
    State state;
    if (desired.isEmpty()) state = offNames.isEmpty() ? State.NO_CANDIDATES : State.ALL_OFF;
    else if (!refusedNames.isEmpty()) state = State.PARTIAL;
    else state = State.OK;
    return new Snapshot(
        state,
        wantedIps.size(),
        held.size(),
        java.util.List.copyOf(offNames),
        java.util.Collections.unmodifiableList(refusedNames),
        java.util.Collections.unmodifiableList(items));
  }
}
