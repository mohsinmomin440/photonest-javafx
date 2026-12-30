package com.photonest.core;

/**
 * Unchecked application exception carrying a user-readable message and optional cause.
 */
public class PhotonestException extends RuntimeException {

    public PhotonestException(String message) {
        super(message);
    }

    public PhotonestException(String message, Throwable cause) {
        super(message, cause);
    }
}
