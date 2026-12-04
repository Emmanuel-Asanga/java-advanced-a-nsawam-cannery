package com.amalitech.cannery.record;

/**
 * One line of a shift log. Sealed: these are the only kinds, and the compiler knows it.
 *
 * <p>To add a kind (e.g. Rework): add a record to {@code permits}; FileTally.accept then
 * stops compiling until its accounting rule is written. Map its token in parseLine and
 * add a sample line to the record-type coverage test. Review rule: no {@code default}
 * in a switch over ProductionRecord, or the compiler can no longer catch a missing kind.
 */
public sealed interface ProductionRecord permits Standard, QualityHold {
    String line();
    String runId();
    long cases();
}
