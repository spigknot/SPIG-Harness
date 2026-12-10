package com.deepseekharness.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Local VPN network facts for Tailscale self-name discovery: the VPN
 * interface name plus the DNS resolvers and search domains the VPN itself
 * assigns. Pure lookup, no side effects, never on the request path.
 */
public final class LanVpnNetworks {
  private LanVpnNetworks() {}

  public static final class VpnInfo {
    public final Network network;
    public final String ifName;
    public final List<InetSocketAddress> dnsServers;
    public final List<String> domains;

    VpnInfo(
        Network network, String ifName, List<InetSocketAddress> dnsServers, List<String> domains) {
      this.network = network;
      this.ifName = ifName;
      this.dnsServers = dnsServers;
      this.domains = domains;
    }
  }

  /** The first active VPN network, or null when absent/unreadable. */
  public static VpnInfo current(Context context) {
    try {
      if (context == null) return null;
      ConnectivityManager connectivity =
          context.getApplicationContext().getSystemService(ConnectivityManager.class);
      if (connectivity == null) return null;
      Network[] networks = connectivity.getAllNetworks();
      if (networks == null) return null;
      for (Network network : networks) {
        if (network == null) continue;
        NetworkCapabilities capabilities;
        try {
          capabilities = connectivity.getNetworkCapabilities(network);
        } catch (RuntimeException unknown) {
          continue;
        }
        if (capabilities == null
            || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
        LinkProperties link;
        try {
          link = connectivity.getLinkProperties(network);
        } catch (RuntimeException unknown) {
          continue;
        }
        if (link == null || link.getInterfaceName() == null) continue;
        List<InetSocketAddress> dns = new ArrayList<>();
        try {
          for (InetAddress address : link.getDnsServers()) {
            if (address != null) dns.add(new InetSocketAddress(address, 53));
          }
        } catch (RuntimeException unknown) {
          continue;
        }
        if (dns.isEmpty()) continue;
        List<String> domains = new ArrayList<>();
        try {
          String raw = link.getDomains();
          if (raw != null) {
            for (String part : raw.trim().split("\\s+")) {
              if (!part.isEmpty() && !domains.contains(part)) domains.add(part);
            }
          }
        } catch (RuntimeException unknown) {
          // Search domains are a hint only; the DNS servers decide.
        }
        return new VpnInfo(
            network,
            link.getInterfaceName(),
            Collections.unmodifiableList(dns),
            Collections.unmodifiableList(domains));
      }
      return null;
    } catch (RuntimeException | LinkageError unavailable) {
      return null;
    }
  }
}
