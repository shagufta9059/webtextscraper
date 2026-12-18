package com.webtextscraper.controller;

import com.webtextscraper.model.ScrapeRequest;
import com.webtextscraper.model.ScrapeResult;
import com.webtextscraper.service.ScrapeException;
import com.webtextscraper.service.WebScrapeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = {
        "http://localhost:5173",
        "https://webtextscraper-frontend.onrender.com"
})
public class WebScrapeController {
    private static final Logger LOG = LoggerFactory.getLogger(WebScrapeController.class);
    private final WebScrapeService webScrapeService;
    private final Semaphore requestLimiter = new Semaphore(2);

    public WebScrapeController(WebScrapeService webScrapeService) {
        this.webScrapeService = webScrapeService;
    }

    @GetMapping(value = "/health", produces = MediaType.TEXT_PLAIN_VALUE)
    public String health() {
        return "OK";
    }

    @PostMapping(value = "/scrape", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> scrapeWebsite(@RequestBody ScrapeRequest request,
                                           @RequestParam(name = "slow", defaultValue = "false") boolean slow) {
        if (request == null || request.getUrl() == null || request.getUrl().isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL", "Please enter a website URL.");
        }
        return execute(() -> webScrapeService.scrape(request.getUrl(), slow));
    }

    @PostMapping(value = "/extract-html", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> extractHtml(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_FILE", "Choose a non-empty HTML file.");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).matches(".*\\.html?")) {
            return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_FILE", "Choose a .html or .htm file.");
        }
        if (file.getSize() > WebScrapeService.MAX_BODY_BYTES) {
            return oversizedFile();
        }
        return execute(() -> {
            try (var input = file.getInputStream()) {
                return webScrapeService.extractHtml(input);
            } catch (IOException e) {
                throw new ScrapeException(HttpStatus.BAD_REQUEST, "FILE_READ_ERROR", "Unable to read this HTML file.");
            }
        });
    }

    private ResponseEntity<?> execute(Supplier<ScrapeResult> action) {
        if (!requestLimiter.tryAcquire()) {
            return error(HttpStatus.TOO_MANY_REQUESTS, "SERVER_BUSY", "Server is busy. Please try again shortly.");
        }
        long start = System.nanoTime();
        try {
            return ResponseEntity.ok(action.get());
        } catch (ScrapeException e) {
            LOG.info("Extraction failed: {}", e.code());
            return error(e.status(), e.code(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_URL",
                    "Please enter a valid public website URL. Private networks and nonstandard ports are not allowed.");
        } catch (RuntimeException e) {
            LOG.warn("Unexpected extraction failure: {}", e.getClass().getSimpleName());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "EXTRACTION_ERROR", "Unable to extract text. Please try again.");
        } finally {
            requestLimiter.release();
            LOG.info("Extraction completed in {} ms", (System.nanoTime() - start) / 1_000_000);
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<?> malformedRequest() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Please send a valid website URL.");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> oversizedFile() {
        return error(HttpStatus.CONTENT_TOO_LARGE, "CONTENT_TOO_LARGE", "The HTML file exceeds the 4 MB limit.");
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("code", code, "error", message));
    }
}
