package com.webtextscraper.service;

import okhttp3.*;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class WebScrapeServiceTest {
    private static WebScrapeService service(Interceptor interceptor) {
        return new WebScrapeService(new OkHttpClient.Builder().addInterceptor(interceptor)
                .followRedirects(false).followSslRedirects(false).build());
    }

    private static Response fixture(Request request, int code, String body, String location) {
        Response.Builder builder = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Fixture")
                .body(ResponseBody.create(body, MediaType.parse("text/html; charset=UTF-8")));
        if (location != null) builder.header("Location", location);
        return builder.build();
    }

    @Test void followsRelativeRedirectAndReturnsFinalUrl() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(chain -> {
            var request = chain.request();
            if (calls.incrementAndGet() == 1) return fixture(request, 302, "", "/article");
            return fixture(request, 200, "<title>Article</title><p>Readable content</p>", null);
        });
        var result = service.scrape("https://example.com/short");
        assertEquals("https://example.com/article", result.getUrl());
        assertEquals("Readable content", result.getText());
        assertEquals(2, calls.get());
    }

    @Test void blocksRedirectIntoPrivateNetworkBeforeSecondRequest() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(chain -> {
            calls.incrementAndGet();
            return fixture(chain.request(), 302, "", "http://169.254.169.254");
        });
        assertThrows(ScrapeException.class, () -> service.scrape("https://example.com"));
        assertEquals(1, calls.get());
    }

    @Test void blocksPrivateHttpsRedirectBeforeSecondRequest() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(chain -> {
            calls.incrementAndGet();
            return fixture(chain.request(), 302, "", "https://127.0.0.1");
        });
        assertThrows(IllegalArgumentException.class, () -> service.scrape("https://example.com"));
        assertEquals(1, calls.get());
    }

    @Test void stopsRedirectLoop() {
        var service = service(chain -> fixture(chain.request(), 302, "", "/"));
        assertEquals("REDIRECT_ERROR", assertThrows(ScrapeException.class,
                () -> service.scrape("https://example.com/")).code());
    }

    @Test void reports403And429WithoutRetrying() {
        for (int code : new int[] {403, 429}) {
            AtomicInteger calls = new AtomicInteger();
            var service = service(chain -> {
                calls.incrementAndGet();
                return fixture(chain.request(), code, "blocked", null);
            });
            var error = assertThrows(ScrapeException.class, () -> service.scrape("https://example.com"));
            assertEquals(code == 403 ? "ACCESS_BLOCKED" : "UPSTREAM_RATE_LIMIT", error.code());
            assertEquals(1, calls.get());
        }
    }

    @Test void slowModeUsesLongerTimeoutsWithoutRetryingBlockedResponses() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(chain -> {
            assertEquals(6_000, chain.connectTimeoutMillis());
            assertEquals(14_000, chain.readTimeoutMillis());
            calls.incrementAndGet();
            return fixture(chain.request(), 403, "blocked", null);
        });
        assertEquals("ACCESS_BLOCKED", assertThrows(ScrapeException.class,
                () -> service.scrape("https://example.com", true)).code());
        assertEquals(1, calls.get());
    }

    @Test void reports405WithoutChangingGetOrRetrying() {
        AtomicInteger calls = new AtomicInteger();
        var service = service(chain -> {
            assertEquals("GET", chain.request().method());
            calls.incrementAndGet();
            return fixture(chain.request(), 405, "method rejected", null);
        });
        var error = assertThrows(ScrapeException.class, () -> service.scrape("https://example.com"));
        assertEquals("UPSTREAM_METHOD_REJECTED", error.code());
        assertEquals(1, calls.get());
    }

    @Test void acceptsLargeHtmlWithinNewBound() throws Exception {
        var service = service(chain -> { throw new AssertionError("Unexpected network call"); });
        String html = "<p>Readable article</p><script>" + "x".repeat(1_600_000) + "</script>";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        assertTrue(bytes.length > 1_500_000 && bytes.length < WebScrapeService.MAX_BODY_BYTES);
        var result = service.extractHtml(new ByteArrayInputStream(bytes));
        assertEquals("Readable article", result.getText());
    }

    @Test void parsesSavedHtmlWithoutNetwork() throws Exception {
        var service = service(chain -> { throw new AssertionError("Unexpected network call"); });
        var result = service.extractHtml(new ByteArrayInputStream(
                "<p>Saved content</p><script>ignore()</script>".getBytes(StandardCharsets.UTF_8)));
        assertEquals("Saved content", result.getText());
        assertEquals("", result.getUrl());
    }

    @Test void enforcesBodySizeLimit() {
        var service = service(chain -> { throw new AssertionError("Unexpected network call"); });
        var bytes = new byte[WebScrapeService.MAX_BODY_BYTES + 1];
        assertEquals("CONTENT_TOO_LARGE", assertThrows(ScrapeException.class,
                () -> service.extractHtml(new ByteArrayInputStream(bytes))).code());
    }
}
