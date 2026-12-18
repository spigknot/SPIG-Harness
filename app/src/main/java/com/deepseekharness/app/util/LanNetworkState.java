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

  // 首次观察建立基线；稳定网络每五个有效周期补查一次，不能因此中断已有连接。
  private static final int RETRY_POLLS = 5;
  private int stablePolls;

  public enum Action {
    IDLE,
    RETRY,
    CHANGED
  }

  public synchronized Action observe() {
    Set<String> current = source.get();
    if (current == null) return Action.IDLE;
    current = Set.copyOf(current);
    Set<String> last = previous;
    previous = current;
    if (last == null) return Action.IDLE;
    if (!last.equals(current)) {
      stablePolls = 0;
      return Action.CHANGED;
    }
    if (++stablePolls < RETRY_POLLS) return Action.IDLE;
    stablePolls = 0;
    return Action.RETRY;
  }

  /** 只报告真实网络变化；周期补查不触发连接回收。 */
  public boolean poll() {
    return observe() == Action.CHANGED;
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
