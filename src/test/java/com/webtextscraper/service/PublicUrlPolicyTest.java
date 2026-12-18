package com.webtextscraper.service;

import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PublicUrlPolicyTest {
    @Test void stripsBrowserFragmentAndPreservesQuery() {
        assertEquals("https://example.com/docs?q=java", PublicUrlPolicy.validate("https://example.com/docs?q=java#section").toString());
    }

    @Test void blocksUnsafeInputs() {
        for (String url : List.of("file:///etc/passwd", "http://127.0.0.1", "http://127.1", "http://2130706433",
                "http://[::1]", "http://169.254.169.254/latest/meta-data", "http://localhost",
                "https://company.internal", "https://example.com:8080", "https://user:pass@example.com",
                "http://localhost.", "http://metadata.google.internal")) {
            assertThrows(IllegalArgumentException.class, () -> PublicUrlPolicy.validate(url), url);
        }
    }

    @Test void blocksRestrictedDnsAnswers() throws Exception {
        for (String ip : List.of("127.0.0.1", "10.1.2.3", "100.64.1.2", "169.254.169.254", "172.31.1.2",
                "192.168.1.2", "192.0.2.1", "198.18.0.1", "224.0.0.1", "::1", "fc00::1", "fe80::1",
                "64:ff9b::a00:1", "2002:7f00:1::1", "2001:db8::1", "::ffff:127.0.0.1")) {
            assertFalse(PublicUrlPolicy.isPublicAddress(InetAddress.getByName(ip)), ip);
        }
        assertTrue(PublicUrlPolicy.isPublicAddress(InetAddress.getByName("8.8.8.8")));
        assertTrue(PublicUrlPolicy.isPublicAddress(InetAddress.getByName("2606:4700::1111")));
    }
}
