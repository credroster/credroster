package dev.credroster.common;

import io.micronaut.http.HttpStatus;

/** A failure that maps directly to an HTTP status and a message safe to show the caller. */
public class CredrosterException extends RuntimeException {

    private final HttpStatus status;

    public CredrosterException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    public static CredrosterException notFound(String what) {
        return new CredrosterException(HttpStatus.NOT_FOUND, what + " not found");
    }

    public static CredrosterException unauthorized(String message) {
        return new CredrosterException(HttpStatus.UNAUTHORIZED, message);
    }

    public static CredrosterException forbidden(String message) {
        return new CredrosterException(HttpStatus.FORBIDDEN, message);
    }

    public static CredrosterException invalid(String message) {
        return new CredrosterException(HttpStatus.BAD_REQUEST, message);
    }

    public static CredrosterException unavailable(String message) {
        return new CredrosterException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    public static CredrosterException conflict(String message) {
        return new CredrosterException(HttpStatus.CONFLICT, message);
    }
}
