package com.vela.followup;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Reading the upkeep plan ("every 6-8 weeks") into the weeks until the next visit. */
class NextVisitServiceTest {

    @Test
    void readsWeeksFromThePlanText() {
        assertEquals(6, NextVisitService.weeksIn("Every 6-8 weeks"));
        assertEquals(6, NextVisitService.weeksIn("6–8 weeks for a gloss refresh"));
        assertEquals(4, NextVisitService.weeksIn("Trim every 4 wks"));
        assertEquals(10, NextVisitService.weeksIn("10 to 12 weeks"));
        assertEquals(12, NextVisitService.weeksIn("Every 3 months"));
        assertEquals(4, NextVisitService.weeksIn("1 month"));
        assertNull(NextVisitService.weeksIn("As needed"));
        assertNull(NextVisitService.weeksIn(null));
        assertNull(NextVisitService.weeksIn("0 weeks"));
    }

    @Test
    void fallsBackToTheSummaryMaintenance() {
        assertEquals(5, NextVisitService.weeksOf(Map.of("maintenanceCycle", "5 weeks", "summary", Map.of("maintenance", "8 weeks"))));
        assertEquals(8, NextVisitService.weeksOf(Map.of("summary", Map.of("maintenance", "Touch-up in 8 weeks"))));
        assertNull(NextVisitService.weeksOf(Map.of()));
    }
}
