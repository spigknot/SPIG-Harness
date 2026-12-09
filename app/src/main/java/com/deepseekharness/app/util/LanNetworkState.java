package com.deepseekharness.app.util;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.NetworkInterface;
import java.util.*;
import java.util.function.Supplier;

/** Local interface identity only; no routing, credentials or remote probes. */
public final class LanNetworkState {
  private final Supplier<Set<String>> source;
  private Set<String> previous;

  public LanNetworkState() {
    this(LanNetworkState::capture);
  }

  LanNetworkState(Supplier<Set<String>> source) {
    this.source = Objects.requireNonNull(source);
  }

  /** Unknown observations preserve the last known state and do not cause churn. */
  public synchronized boolean poll() {
    Set<String> current = source.get();
    if (current == null) return false;
    current = Set.copyOf(current);
    boolean changed = previous != null && !previous.equals(current);
    previous = current;
    return changed;
  }

  private static Set<String> capture() {
    try {
      Set<String> result = new HashSet<>();
      Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
      if (interfaces == null) return null;
      while (interfaces.hasMoreElements()) {
        NetworkInterface network = interfaces.nextElement();
        if (!network.isUp() || network.isLoopback()) continue;
        String name = network.getName();
        if (name == null) continue;
        // Cellular/VPN transitions do not retire a still usable LAN connection.
        // Every usable address is tracked regardless of interface name or
        // point-to-point flag; the serving policy decides separately.
        var addresses = network.getInetAddresses();
        while (addresses.hasMoreElements()) {
          var address = addresses.nextElement();
          String literal = address.getHostAddress();
          boolean usable =
              address instanceof Inet4Address
                  ? LanAddressPolicy.usableIpv4(literal)
                  : address instanceof Inet6Address && LanAddressPolicy.usableIpv6(literal);
          if (usable) result.add(name + ":" + network.getIndex() + ":" + literal);
        }
      }
      return result;
    } catch (java.net.SocketException | SecurityException unknown) {
      return null;
    }
  }
}
