package com.amalitech.cannery.tally;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.SequencedSet;
import java.util.TreeMap;

/**
 * An immutable tally: per-line shippable cases (sorted by line), held cases and the
 * distinct held-run notes (in first-seen order). Records make the fields final, but a
 * final reference to a mutable collection is not enough, so the compact constructor
 * stores unmodifiable copies. Safe to share between threads.
 */
public record TallyResult(Map<String, Long> shippableByLine, long heldCases, SequencedSet<String> heldRunNotes) {

    static final TallyResult EMPTY = new TallyResult(Map.of(), 0, new LinkedHashSet<>());

    public TallyResult {
        shippableByLine = Collections.unmodifiableSortedMap(new TreeMap<>(shippableByLine));
        heldRunNotes = Collections.unmodifiableSequencedSet(new LinkedHashSet<>(heldRunNotes));
    }

    // Sums the per-line totals and held cases; notes are a union, this result's first.
    // Associative, with EMPTY as identity, so the outcome does not depend on how files
    // were spread over threads.
    TallyResult merge(TallyResult other) {
        Map<String, Long> lines = new TreeMap<>(shippableByLine);
        other.shippableByLine.forEach((line, cases) -> lines.merge(line, cases, Long::sum));
        SequencedSet<String> notes = new LinkedHashSet<>(heldRunNotes);
        notes.addAll(other.heldRunNotes);
        return new TallyResult(lines, heldCases + other.heldCases, notes);
    }

    public long grandTotal() {
        return shippableByLine.values().stream().mapToLong(Long::longValue).sum();
    }
}
