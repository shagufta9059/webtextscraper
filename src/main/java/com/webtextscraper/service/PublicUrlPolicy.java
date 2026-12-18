package com.webtextscraper.service;

import okhttp3.Dns;
import okhttp3.HttpUrl;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Checks each URL and the actual DNS addresses OkHttp uses to connect. */
final class PublicUrlPolicy {
    private PublicUrlPolicy() {}

    static HttpUrl validate(String raw) {
        if (raw == null || raw.isBlank()) throw invalid();
        String value = raw.strip();
        if (value.length() > 2048 || value.chars().anyMatch(c -> c < 32 || c == 127)
                || value.indexOf('\\') >= 0) throw invalid();
        if (!value.matches("(?i)^https?://.+")) throw invalid();

        HttpUrl url = HttpUrl.parse(value);
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()
                || value.substring(value.indexOf("://") + 3).split("[/?#]", 2)[0].contains("@")) {
            throw invalid();
        }
        if (url.port() != (url.isHttps() ? 443 : 80)) {
            throw new IllegalArgumentException("Only standard HTTP and HTTPS ports are allowed.");
        }

        String host = url.host().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        // Reject all IP literals (including alternative IPv4 forms), single-label and internal names.
        if (!host.contains(".") || host.contains(":") || host.matches("[0-9.]+")
                || host.equals("localhost") || host.endsWith(".localhost")
                || host.endsWith(".local") || host.endsWith(".internal")
                || host.endsWith(".test") || host.endsWith(".invalid")
                || host.endsWith(".example") || host.endsWith(".home.arpa")
                || host.endsWith(".onion")) {
            throw new IllegalArgumentException("Only public website domain names are allowed.");
        }
        // Browser fragments are not transmitted to the origin.
        return url.newBuilder().fragment(null).build();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Please enter a valid public HTTP or HTTPS website URL.");
    }

    static final class SafeDns implements Dns {
        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            List<InetAddress> addresses = Arrays.asList(InetAddress.getAllByName(hostname));
            if (addresses.isEmpty() || addresses.stream().anyMatch(a -> !isPublicAddress(a))) {
                throw new RestrictedAddressException();
            }
            return addresses;
        }
    }

    static final class RestrictedAddressException extends UnknownHostException {
        RestrictedAddressException() { super("Restricted network address"); }
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) return false;

        byte[] bytes = address.getAddress();
        int a = bytes[0] & 255, b = bytes[1] & 255;
        if (bytes.length == 4) {
            int c = bytes[2] & 255;
            return !(a == 0 || a == 10 || a == 127 || a >= 224
                    || (a == 100 && b >= 64 && b <= 127)
                    || (a == 169 && b == 254)
                    || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && (b == 168 || (b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
                    || (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                    || (a == 203 && b == 0 && c == 113));
        }
        // Conservative IPv6 policy: global unicast only, excluding special/transition/documentation ranges.
        if (bytes.length != 16 || (a & 0xe0) != 0x20) return false;
        if (a == 0x20 && (b == 1 || b == 2)) {
            // 2001::/23 special-use (including Teredo), 2001:db8::/32 docs, 2002::/16 6to4.
            int c = bytes[2] & 255, d = bytes[3] & 255;
            if (b == 2 || c <= 1 || (c == 0x0d && d == 0xb8)) return false;
        }
        // 3fff::/20 documentation.
        return !(a == 0x3f && b == 0xff && (bytes[2] & 0xf0) == 0);
    }
}
