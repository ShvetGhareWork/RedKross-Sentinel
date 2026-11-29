package com.redkross.sentinel.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.*;

@Slf4j
@Component
public class SsrfProtectionValidator {

    private final List<CidrRange> allowedCidrs = new ArrayList<>();

    public SsrfProtectionValidator(
            @Value("${sentinel.security.ssrf.allowed-cidrs:172.28.0.0/16}") String allowedCidrsConfig
    ) {
        if (allowedCidrsConfig != null && !allowedCidrsConfig.trim().isEmpty()) {
            for (String cidr : allowedCidrsConfig.split(",")) {
                String trimmed = cidr.trim();
                if (!trimmed.isEmpty()) {
                    try {
                        allowedCidrs.add(new CidrRange(trimmed));
                    } catch (Exception e) {
                        log.error("Failed to parse allowed CIDR {}: {}", trimmed, e.getMessage());
                    }
                }
            }
        }
    }

    public void validateEndpoint(String urlString) {
        if (urlString == null || urlString.trim().isEmpty()) {
            throw new SsrfException("Health endpoint URL cannot be empty");
        }

        URI uri;
        try {
            uri = URI.create(urlString.trim());
        } catch (Exception e) {
            throw new SsrfException("Invalid endpoint URI syntax: " + e.getMessage());
        }

        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new SsrfException("Disallowed URI scheme: '" + scheme + "'. Only HTTP and HTTPS are permitted.");
        }

        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new SsrfException("Missing host in endpoint URL");
        }

        // Pre-flight DNS resolution
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new SsrfException("DNS resolution failed for host: " + host);
        }

        for (InetAddress addr : addresses) {
            validateAddress(addr, host);
        }
    }

    private void validateAddress(InetAddress address, String host) {
        // 1. Loopback check (127.0.0.0/8, ::1)
        if (address.isLoopbackAddress()) {
            throw new SsrfException("Access to loopback address (" + address.getHostAddress() + ") is prohibited for host: " + host);
        }

        // 2. Link-local & cloud metadata (169.254.0.0/16, fe80::/10)
        if (address.isLinkLocalAddress()) {
            throw new SsrfException("Access to link-local/metadata address (" + address.getHostAddress() + ") is prohibited for host: " + host);
        }

        // 3. AWS / GCP / Azure metadata explicit check (169.254.169.254)
        if ("169.254.169.254".equals(address.getHostAddress())) {
            throw new SsrfException("Access to cloud metadata endpoint (169.254.169.254) is strictly prohibited");
        }

        // 4. Any-local or multicast
        if (address.isAnyLocalAddress() || address.isMulticastAddress()) {
            throw new SsrfException("Access to wildcard or multicast address (" + address.getHostAddress() + ") is prohibited");
        }

        // 5. Site-local / private address (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16)
        if (address.isSiteLocalAddress()) {
            boolean isAllowed = false;
            for (CidrRange allowed : allowedCidrs) {
                if (allowed.contains(address)) {
                    isAllowed = true;
                    break;
                }
            }
            if (!isAllowed) {
                throw new SsrfException("Access to internal/private network IP (" + address.getHostAddress() + ") is prohibited without explicit whitelist");
            }
        }
    }

    public static class CidrRange {
        private final byte[] networkAddress;
        private final int prefixLength;

        public CidrRange(String cidr) throws UnknownHostException {
            String[] parts = cidr.split("/");
            this.networkAddress = InetAddress.getByName(parts[0]).getAddress();
            this.prefixLength = parts.length > 1 ? Integer.parseInt(parts[1]) : networkAddress.length * 8;
        }

        public boolean contains(InetAddress address) {
            byte[] target = address.getAddress();
            if (target.length != networkAddress.length) {
                return false;
            }

            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (target[i] != networkAddress[i]) {
                    return false;
                }
            }

            int remainingBits = prefixLength % 8;
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (target[fullBytes] & mask) == (networkAddress[fullBytes] & mask);
            }

            return true;
        }
    }
}
