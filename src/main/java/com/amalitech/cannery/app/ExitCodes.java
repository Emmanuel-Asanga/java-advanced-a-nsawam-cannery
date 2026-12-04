package com.amalitech.cannery.app;

/**
 * Process exit codes. Scripts and schedulers rely on them: 0 means the report (or the
 * stress check) can be trusted; anything else means it cannot.
 */
final class ExitCodes {

    static final int OK = 0;
    static final int FAILED = 1;

    private ExitCodes() {
    }
}
