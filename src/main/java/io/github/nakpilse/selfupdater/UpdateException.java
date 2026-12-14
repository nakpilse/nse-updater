package io.github.nakpilse.selfupdater;

/** Raised when an update cannot be fetched, verified, validated or installed. Production files are left untouched or restored. */
public class UpdateException extends RuntimeException {

    public UpdateException(String message) {
        super(message);
    }

    public UpdateException(String message, Throwable cause) {
        super(message, cause);
    }
}
