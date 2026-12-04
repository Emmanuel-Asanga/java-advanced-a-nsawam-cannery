package com.amalitech.cannery.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The known correct answer for the sample data, kept in EXPECTED.txt as one line:
 * {@code grandTotal,heldCases,heldRunNotes}. {@link DataGenerator} works the values out
 * and writes them; {@link StressHarness} reads them and compares every run against them.
 * This record only knows the file format, not how the values are calculated.
 */
record ExpectedTotals(long grandTotal, long heldCases, int heldRunNotes) {

    static final String FILE_NAME = "EXPECTED.txt";

    static ExpectedTotals read(Path dataDir) throws IOException {
        String[] fields = Files.readString(dataDir.resolve(FILE_NAME)).trim().split(",");
        return new ExpectedTotals(Long.parseLong(fields[0]), Long.parseLong(fields[1]), Integer.parseInt(fields[2]));
    }

    void write(Path dataDir) throws IOException {
        Files.writeString(dataDir.resolve(FILE_NAME), grandTotal + "," + heldCases + "," + heldRunNotes + "\n");
    }
}
