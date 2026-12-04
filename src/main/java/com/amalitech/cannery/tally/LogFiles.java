package com.amalitech.cannery.tally;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Finds the log files in a folder and opens them, counting every reader opened and closed. */
public final class LogFiles {

    /** Which files in the data folder are shift logs. */
    public static final String LOG_GLOB = "*.log";

    // Counts every log reader opened and closed. The stress mode reports them.
    // Private, so only openLog can count; everyone else can read them, and the stress
    // harness can reset them before a series of runs.
    private static final AtomicInteger READERS_OPENED = new AtomicInteger();
    private static final AtomicInteger READERS_CLOSED = new AtomicInteger();

    private LogFiles() {
    }

    public static int readersOpened() {
        return READERS_OPENED.get();
    }

    public static int readersClosed() {
        return READERS_CLOSED.get();
    }

    public static void resetReaderCounts() {
        READERS_OPENED.set(0);
        READERS_CLOSED.set(0);
    }

    static BufferedReader openLog(Path f) throws IOException {
        READERS_OPENED.incrementAndGet();
        return new BufferedReader(new FileReader(f.toFile())) {
            @Override public void close() throws IOException {
                READERS_CLOSED.incrementAndGet();
                super.close();
            }
        };
    }

    static List<Path> listData(Path dir) throws IOException {
        List<Path> logFiles = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir, LOG_GLOB)) {
            for (Path logFile : entries) logFiles.add(logFile);
        }
        logFiles.sort(Comparator.naturalOrder());
        return logFiles;
    }
}
