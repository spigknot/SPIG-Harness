package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Credential-free LAN address snapshot. A configured switch is never evidence
 * of a listener: services are built only from the addresses the listener
 * actually holds, so an unbound address is never offered as a URL.
 */
public final class LanAccessPresentation {
  public enum State {
    DISABLED,
    PERMISSION_REQUIRED,
    WAITING_AUTH,
    LISTENER_UNAVAILABLE,
    DISCOVERY_DENIED,
    DISCOVERY_FAILED,
    NO_ADDRESS,
    READY
  }

  public final State state;
  public final long generation;
  public final List<String> services;

  private LanAccessPresentation(State state, long generation, List<String> services) {
    this.state = state;
    this.generation = generation;
    this.services = List.copyOf(services);
  }

  /**
   * @param bound the numeric addresses the listener currently holds, in
   *     display order; only these become service URLs. IPv6 literals are
   *     bracketed; anything non-numeric is skipped, never resolved.
   */
  public static LanAccessPresentation capture(
      boolean enabled,
      boolean permission,
      long generation,
      boolean authenticated,
      int currentListenerPort,
      LanAddressPolicy.Discovery discovery,
      List<String> bound) {
    State state;
    List<String> services = new ArrayList<>();
    if (!enabled) state = State.DISABLED;
    else if (!permission) state = State.PERMISSION_REQUIRED;
    else if (generation <= 0 || !authenticated) state = State.WAITING_AUTH;
    else if (discovery == null || discovery.failure() == LanAddressPolicy.Failure.INTERFACES)
      state = State.DISCOVERY_FAILED;
    else if (discovery.failure() == LanAddressPolicy.Failure.PERMISSION)
      state = State.DISCOVERY_DENIED;
    else if (bound != null && !bound.isEmpty() && currentListenerPort >= 1) {
      // Even an injected or stale bound list cannot publish a hostname,
      // loopback URL, token or unbracketed IPv6 literal as a LAN address.
      for (String address : bound) {
        if (!LanAddressPolicy.usableIpv4(address) && !LanAddressPolicy.usableIpv6(address))
          continue;
        String service =
            "http://" + LanAddressPolicy.bracket(address) + ":" + currentListenerPort + "/";
        if (!services.contains(service)) services.add(service);
      }
      state = services.isEmpty() ? State.NO_ADDRESS : State.READY;
    } else if (currentListenerPort < 1 || currentListenerPort > 65535)
      state = State.LISTENER_UNAVAILABLE;
    else state = State.NO_ADDRESS;
    return new LanAccessPresentation(state, generation, services);
  }

  public boolean stillOffers(long currentGeneration, String service) {
    return state == State.READY && generation == currentGeneration && services.contains(service);
  }
}
