package com.webtextscraper.service;

import com.webtextscraper.model.ScrapeResult;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Service
public class WebScrapeService {
    public static final int MAX_BODY_BYTES = 4_000_000;
    private static final int MAX_REDIRECTS = 5;
    private static final int FETCH_BUDGET_MS = 12_000;
    private static final int SLOW_FETCH_BUDGET_MS = 20_000;
    private final OkHttpClient httpClient;
    private final OkHttpClient slowHttpClient;

    public WebScrapeService() {
        this(new OkHttpClient.Builder()
                .dns(new PublicUrlPolicy.SafeDns())
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(7, TimeUnit.SECONDS)
                .callTimeout(FETCH_BUDGET_MS, TimeUnit.MILLISECONDS)
                .build());
    }

    // Package-private constructor for deterministic HTTP fixture tests.
    WebScrapeService(OkHttpClient httpClient) {
        this.httpClient = httpClient;
        // Share the existing connection pool, DNS policy and interceptors.
        this.slowHttpClient = httpClient.newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(14, TimeUnit.SECONDS)
                .callTimeout(SLOW_FETCH_BUDGET_MS, TimeUnit.MILLISECONDS)
                .build();
    }

    public ScrapeResult scrape(String url) {
        return scrape(url, false);
    }

    public ScrapeResult scrape(String url, boolean slow) {
        HttpUrl current = PublicUrlPolicy.validate(url);
        OkHttpClient client = slow ? slowHttpClient : httpClient;
        int budgetMs = slow ? SLOW_FETCH_BUDGET_MS : FETCH_BUDGET_MS;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs);
        Set<String> visited = new HashSet<>();
        try {
            for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
                if (!visited.add(current.toString())) throw redirectError();
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw timeout();
                Request request = new Request.Builder()
                        .url(current)
                        .header("User-Agent", "Mozilla/5.0 (compatible; WebTextScraper/1.1)")
                        .header("Accept", "text/html, application/xhtml+xml;q=0.9, text/plain;q=0.5")
                        .get().build();
                Call call = client.newCall(request);
                call.timeout().timeout(remaining, TimeUnit.NANOSECONDS);
                try (Response response = call.execute()) {
                    if (isRedirect(response.code())) {
                        String location = response.header("Location");
                        HttpUrl resolved = location == null ? null : current.resolve(location);
                        if (redirect == MAX_REDIRECTS || resolved == null) throw redirectError();
                        // Do not allow HTTPS to downgrade or redirect to a private/nonstandard URL.
                        if (current.isHttps() && !resolved.isHttps()) throw redirectError();
                        current = PublicUrlPolicy.validate(resolved.toString());
                        continue;
                    }
                    if (!response.isSuccessful()) throw upstreamError(response.code());
                    ResponseBody body = response.body();
                    if (body == null) throw noContent();
                    MediaType type = body.contentType();
                    String mime = type == null ? "" : (type.type() + "/" + type.subtype()).toLowerCase(Locale.ROOT);
                    if (!mime.isEmpty() && !mime.equals("text/html") && !mime.equals("application/xhtml+xml")
                            && !mime.equals("text/plain")) {
                        throw new ScrapeException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_CONTENT",
                                "This link does not return a supported webpage or plain text document.");
                    }
                    if (body.contentLength() > MAX_BODY_BYTES) throw tooLarge();
                    byte[] bytes = readLimited(body.byteStream());
                    if (mime.equals("text/plain")) {
                        Charset charset = type.charset(java.nio.charset.StandardCharsets.UTF_8);
                        // Escape literal text instead of accidentally interpreting HTML-like code.
                        Document doc = Document.createShell(current.toString());
                        doc.body().appendElement("pre").text(new String(bytes, charset));
                        return HtmlTextExtractor.extract(doc, current.toString(), true);
                    }
                    Charset charset = type == null ? null : type.charset();
                    Document doc = Jsoup.parse(new ByteArrayInputStream(bytes),
                            charset == null ? null : charset.name(), current.toString());
                    return HtmlTextExtractor.extract(doc, current.toString(), true);
                }
            }
            throw redirectError();
        } catch (PublicUrlPolicy.RestrictedAddressException e) {
            throw new IllegalArgumentException("Private or restricted network addresses are not allowed.");
        } catch (UnknownHostException e) {
            throw new ScrapeException(HttpStatus.BAD_GATEWAY, "DNS_ERROR",
                    "The website domain could not be reached. Check the URL and try again.");
        } catch (InterruptedIOException e) {
            throw timeout();
        } catch (IOException e) {
            throw new ScrapeException(HttpStatus.BAD_GATEWAY, "NETWORK_ERROR",
                    "Could not connect to the website. Try again, or use a saved HTML file.");
        }
    }

    /** Parse an authorized, user-supplied HTML file; no outbound HTTP calls. */
    public ScrapeResult extractHtml(InputStream input) throws IOException {
        byte[] bytes = readLimited(input);
        Document doc = Jsoup.parse(new ByteArrayInputStream(bytes), null, "");
        return HtmlTextExtractor.extract(doc, "", false);
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        try (input) {
            byte[] bytes = input.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) throw tooLarge();
            return bytes;
        }
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static ScrapeException upstreamError(int code) {
        return switch (code) {
            case 401, 403, 407, 451 -> new ScrapeException(HttpStatus.FORBIDDEN, "ACCESS_BLOCKED",
                    "This website does not allow our server to access the page (HTTP " + code
                            + "). Open the original website or use a saved HTML file if permitted.");
            case 405 -> new ScrapeException(HttpStatus.BAD_GATEWAY, "UPSTREAM_METHOD_REJECTED",
                    "The website rejected our GET request (HTTP 405). Open the original page or use a saved HTML file if permitted.");
            case 429 -> new ScrapeException(HttpStatus.TOO_MANY_REQUESTS, "UPSTREAM_RATE_LIMIT",
                    "The website is limiting requests. Wait and try again later.");
            case 404, 410 -> new ScrapeException(HttpStatus.NOT_FOUND, "PAGE_NOT_FOUND",
                    "The webpage no longer exists or the link is incorrect (HTTP " + code + ").");
            default -> new ScrapeException(HttpStatus.BAD_GATEWAY, "UPSTREAM_ERROR",
                    "The website returned an error (HTTP " + code + "). Try again later.");
        };
    }

    private static ScrapeException redirectError() {
        return new ScrapeException(HttpStatus.BAD_GATEWAY, "REDIRECT_ERROR",
                "The website returned too many redirects or an unsafe redirect.");
    }
    private static ScrapeException timeout() {
        return new ScrapeException(HttpStatus.GATEWAY_TIMEOUT, "UPSTREAM_TIMEOUT",
                "The website took too long to respond.");
    }
    private static ScrapeException tooLarge() {
        return new ScrapeException(HttpStatus.CONTENT_TOO_LARGE, "CONTENT_TOO_LARGE",
                "The page or HTML file exceeds the 4 MB extraction limit.");
    }
    private static ScrapeException noContent() {
        return new ScrapeException(HttpStatus.UNPROCESSABLE_CONTENT, "NO_READABLE_TEXT",
                "The website returned no readable text.");
    }
}
