package com.amalitech.cannery.tally;

/** A tally() run failed: a log could not be read or processed, or the deadline passed. */
public final class TallyFailedException extends Exception {
    private static final long serialVersionUID = 1L;

    TallyFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
