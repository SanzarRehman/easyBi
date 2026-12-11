package com.easybi.ingest;

import com.easybi.common.ApiException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Keeps API requests away from EasyBi's own network: every URL (including each redirect and each next-page link) must
 * be http(s), and its host must not resolve to a loopback, link-local (169.254.0.0/16, cloud metadata), private,
 * carrier-grade NAT, unique-local, multicast or unspecified address — unless the host is in
 * {@code easybi.connectors.api.allowed-hosts} or {@code allow-private-networks} is on.
 *
 * <p>Limitation: the HTTP client resolves the name again when connecting, so a DNS server that answers differently
 * the second time (DNS rebinding) is not caught; put an egress proxy or firewall in front for that threat.
 */
@Component
public class SsrfGuard {

    private final List<String> allowedHosts;
    private final boolean allowPrivate;

    public SsrfGuard(IngestProperties properties) {
        this.allowedHosts = properties.api().allowedHostList().stream().map(h -> h.toLowerCase(Locale.ROOT)).toList();
        this.allowPrivate = properties.api().allowPrivateNetworks();
    }

    public void check(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw refused("Only http and https URLs are allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw refused("The URL has no host");
        }
        if (uri.getRawUserInfo() != null) {
            throw refused("Put credentials in the connection's authentication, not in the URL");
        }
        String normalized = host.toLowerCase(Locale.ROOT).replaceAll("^\\[|]$", "");
        if (allowPrivate || hostAllowed(normalized)) {
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(normalized);
        } catch (UnknownHostException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API host " + host + " could not be found");
        }
        for (InetAddress address : addresses) {
            if (internal(address)) {
                throw refused("The API host " + host + " is on a private or local network. An administrator can "
                        + "allow it with easybi.connectors.api.allowed-hosts.");
            }
        }
    }

    boolean hostAllowed(String host) {
        for (String allowed : allowedHosts) {
            if (allowed.startsWith("*.") ? host.endsWith(allowed.substring(1)) : host.equals(allowed)) {
                return true;
            }
        }
        return false;
    }

    static boolean internal(InetAddress a) {
        if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isAnyLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xFF;
            int second = b[1] & 0xFF;
            return first == 0 || (first == 100 && second >= 64 && second <= 127) || first >= 240
                    || (first == 192 && second == 0 && (b[2] & 0xFF) == 0) || (first == 198 && (second & 0xFE) == 18);
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xFE) == 0xFC) {
                return true; // fc00::/7 unique local
            }
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                mapped &= b[i] == 0;
            }
            if (mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                try {
                    return internal(InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ApiException refused(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
