package com.github.fahad_charolia.pulseHook.security.ssrf;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * SSRF guard for customer-supplied webhook URLs.
 * <p>
 * A tenant controls where PulseHook sends HTTP requests, so without a guard they could aim it at the cloud metadata
 * service (169.254.169.254), localhost admin ports, or the internal network. Rules, in order:
 * <ol>
 *   <li>URL must parse, use http(s) (https only if {@code require-https}), have a host, and carry no user-info.</li>
 *   <li>{@code blocked-hosts} are always rejected; {@code allowed-hosts} are always accepted.</li>
 *   <li>Unless {@code allow-private-networks}: EVERY address the host resolves to must be public (not loopback,
 *       private, link-local, CGNAT, multicast, unspecified, IPv6 unique-local).</li>
 * </ol>
 * It runs at registration AND again right before each delivery (DNS can change after registration). A residual
 * DNS-rebinding window between check and connect remains; for hostile multi-tenant hosting also put the workers
 * behind an egress firewall.
 */
@Component
public class EndpointUrlValidator {

    private final PulseHookProperties.Ssrf config;
    private final Function<String, InetAddress[]> resolver;

    @Autowired
    public EndpointUrlValidator(PulseHookProperties properties) {
        this(properties, host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                return null;
            }
        });
    }

    // Test seam: no real DNS.
    public EndpointUrlValidator(PulseHookProperties properties, Function<String, InetAddress[]> resolver) {
        this.config = properties.getSsrf();
        this.resolver = resolver;
    }

    /** @return empty if the URL is acceptable, otherwise a human-readable reason it is not. */
    public Optional<String> problemWith(String url) {
        if (!config.isEnabled()) return Optional.empty();

        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException | NullPointerException e) {
            return Optional.of("URL is not valid");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return Optional.of("URL must use http or https");
        if (config.isRequireHttps() && !scheme.equals("https")) return Optional.of("URL must use https");
        if (uri.getUserInfo() != null) return Optional.of("URL must not contain credentials");

        String host = uri.getHost();
        if (host == null || host.isBlank()) return Optional.of("URL must contain a host");
        host = stripBrackets(host).toLowerCase(Locale.ROOT);

        if (matches(config.getBlockedHosts(), host)) return Optional.of("Host is not allowed");
        if (matches(config.getAllowedHosts(), host)) return Optional.empty();
        if (config.isAllowPrivateNetworks()) return Optional.empty();

        InetAddress[] addresses = resolver.apply(host);
        if (addresses == null || addresses.length == 0) return Optional.of("Host cannot be resolved");
        for (InetAddress address : addresses) {
            if (isInternal(address)) return Optional.of("Host resolves to a private or internal address");
        }
        return Optional.empty();
    }

    static boolean isInternal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xFF;
            int second = b[1] & 0xFF;
            if (first == 0) return true;                                  // 0.0.0.0/8
            if (first == 100 && second >= 64 && second <= 127) return true; // 100.64.0.0/10 carrier-grade NAT
            if (first == 192 && second == 0 && (b[2] & 0xFF) == 0) return true; // 192.0.0.0/24
            if (first == 198 && (second == 18 || second == 19)) return true;    // 198.18.0.0/15 benchmarking
            return first >= 240;                                          // reserved + broadcast
        }
        if (a instanceof Inet6Address) {
            return (b[0] & 0xFE) == 0xFC; // fc00::/7 unique local (site-local fec0::/10 handled above)
        }
        return false;
    }

    private static boolean matches(java.util.List<String> hosts, String host) {
        for (String h : hosts) {
            if (h != null && h.trim().equalsIgnoreCase(host)) return true;
        }
        return false;
    }

    private static String stripBrackets(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }
}
