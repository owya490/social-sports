package com.functions.emails;

/**
 * Represents an HTTP response result with status code and message.
 */
public class HttpResponseResult {

    private final int statusCode;

    private final String message;

    private final String body;

    public HttpResponseResult(int statusCode, String message) {
        this(statusCode, message, "");
    }

    public HttpResponseResult(int statusCode, String message, String body) {
        this.statusCode = statusCode;
        this.message = message;
        this.body = body != null ? body : "";
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getMessage() {
        return message;
    }

    public String getBody() {
        return body;
    }
}

