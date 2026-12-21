package com.traveler.mes.common;

import org.springframework.lang.NonNull;
import java.util.List;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * A business-rule failure. {@code code} is machine-readable; {@code message} is written
 * to be shown as-is on a technician's tablet.
 */
@Getter
public class ApiException extends RuntimeException {
    @NonNull
    private final HttpStatus status;
    private final String code;
    private final List<String> details;

    public ApiException(@NonNull HttpStatus status, String code, String message) {
        this(status, code, message, List.of());
    }

    public ApiException(@NonNull HttpStatus status, String code, String message, List<String> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    @NonNull
    public HttpStatus getStatus() {
        return status;
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public static ApiException invalid(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
}
