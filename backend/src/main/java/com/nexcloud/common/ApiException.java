package com.nexcloud.common;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() { return status; }

    public static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "Not found"); }
    public static ApiException forbidden() { return new ApiException(HttpStatus.FORBIDDEN, "You do not have permission to do this"); }
    public static ApiException conflict(String m) { return new ApiException(HttpStatus.CONFLICT, m); }
    public static ApiException badRequest(String m) { return new ApiException(HttpStatus.BAD_REQUEST, m); }
}
