package com.frilanceos.backend.common.exception;

import java.time.Instant;
import java.util.List;

/**
 * The one error shape every endpoint returns.
 *
 * <p>{@code code} is the machine-readable half, added so a client can say what
 * went wrong <em>in its own language</em>. {@code message} is English prose for
 * developers and logs; a UI that renders it is showing a Ukrainian user English,
 * which this project's frontend rules call a defect. Codes are therefore a
 * contract: a client may switch on them, so renaming one is a breaking change.
 * Null for the errors nobody has needed to localize yet.
 */
public record ApiError(Instant timestamp, int status, String error, String message, List<String> details,
                       String code) {

    public static ApiError of(int status, String error, String message) {
        return new ApiError(Instant.now(), status, error, message, List.of(), null);
    }

    public static ApiError of(int status, String error, String message, List<String> details) {
        return new ApiError(Instant.now(), status, error, message, details, null);
    }

    public static ApiError of(int status, String error, String message, List<String> details, String code) {
        return new ApiError(Instant.now(), status, error, message, details, code);
    }
}
