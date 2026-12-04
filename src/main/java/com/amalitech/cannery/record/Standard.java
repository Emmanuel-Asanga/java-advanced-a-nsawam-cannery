package com.amalitech.cannery.record;

/** Shippable cases produced by a run. */
public record Standard(String line, String runId, long cases) implements ProductionRecord {}
