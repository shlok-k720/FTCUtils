package com.rmsftc.utils.config.vars;

/**
 * A snapshot could not be applied: a stored value does not decode for
 * its var's type, fails the var's validators, or the var is immutable.
 * Thrown by {@link Variables#restore(VarSnapshot, String)} before
 * anything is applied, so a bad snapshot changes no var at all. (Plain
 * storage read/write failures stay {@link java.io.IOException} on
 * {@link VarStorage}.)
 */
public class VarStorageException extends RuntimeException {
    public VarStorageException(String message) {
        super(message);
    }

    public VarStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
