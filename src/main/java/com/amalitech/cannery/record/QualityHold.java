package com.amalitech.cannery.record;

/** Cases put on quality hold: counted apart, and noted for the morning shift. */
public record QualityHold(String line, String runId, long cases) implements ProductionRecord {
    public String note() {
        return "Held: " + cases + " cases on " + line + ", run " + runId;
    }
}
