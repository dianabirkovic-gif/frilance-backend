package com.frilanceos.backend.common.exception;

import org.springframework.http.HttpStatus;

/** Base type for exceptions that should be translated straight into an HTTP error response. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String message) {
        this(status, message, null);
    }

    public ApiException(HttpStatus status, String message, String code) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    /** See {@link ApiError#code()} — null unless a client needs to localize this case. */
    public String getCode() {
        return code;
    }

    /**
     * Tags an error a client is expected to render to a user, so it can pick
     * its own wording instead of showing this exception's English message.
     */
    public ApiException withCode(String code) {
        return new ApiException(status, getMessage(), code);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, message);
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, message);
    }
}