package com.amalitech.cannery.tally;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.SequencedSet;

import com.amalitech.cannery.record.ProductionRecord;
import com.amalitech.cannery.record.QualityHold;
import com.amalitech.cannery.record.Standard;

/**
 * The tally of one log file while it is being read. Mutable, but thread-confined:
 * created, filled and frozen by a single task, and never shared.
 */
final class FileTally {
    private final Map<String, Long> shippableByLine = new HashMap<>();
    private long heldCases;
    private final SequencedSet<String> heldRunNotes = new LinkedHashSet<>();

    // All accounting rules live here. No default: a new ProductionRecord kind is a
    // compile error until its rule is written.
    void accept(ProductionRecord productionRecord) {
        switch (productionRecord) {
            case Standard standard -> shippableByLine.merge(standard.line(), standard.cases(), Long::sum);
            case QualityHold hold -> {
                heldCases += hold.cases();
                heldRunNotes.add(hold.note());   // one note per distinct text, as before
            }
        }
    }

    TallyResult toResult() {
        return new TallyResult(shippableByLine, heldCases, heldRunNotes);
    }
}
