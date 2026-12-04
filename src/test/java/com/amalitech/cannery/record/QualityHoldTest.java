package com.amalitech.cannery.record;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QualityHoldTest {

    @Test
    @DisplayName("a held run's note text is exactly as before")
    void noteTextIsUnchanged() {
        assertEquals("Held: 40 cases on LINE_A, run LINE_A-S1-2",
                new QualityHold("LINE_A", "LINE_A-S1-2", 40).note());
    }
}
