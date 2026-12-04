package com.amalitech.cannery.parse;

import java.nio.file.Path;

/** A log line that does not follow the format. Names the file and the line. */
public final class MalformedRecordException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String file;
    private final int lineNumber;

    MalformedRecordException(Path file, int lineNumber, String reason, Throwable cause) {
        super("line " + lineNumber + ": " + reason, cause);
        this.file = file.toString();
        this.lineNumber = lineNumber;
    }

    String file() {
        return file;
    }

    int lineNumber() {
        return lineNumber;
    }
}
