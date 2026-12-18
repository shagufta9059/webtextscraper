package com.webtextscraper.service;

import org.springframework.http.HttpStatus;

/** Safe, user-facing failure; never includes a remote response body or secret URL. */
public class ScrapeException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public ScrapeException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
