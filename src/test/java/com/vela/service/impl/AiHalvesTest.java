package com.vela.service.impl;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The two halves of one consultation analysis are recognised and linked (plain unit test, no database). */
class AiHalvesTest {

    private static final String DETAILS = """
            CLIENT PROFILE:
            - Client Name: Sample
            - If a test piece is required, flag it in "detectedConflicts". In "agreedFormula", give each zone.
            """;
    private static final String CORE = DETAILS + """
            TASK:
            8. Output strict JSON with ONLY these keys:
            {
              "clarityScore": <whole number 0-100>,
              "whatToDoToday": "...",
              "detectedConflicts": [ { "title": "..." } ]
            }
            """;
    private static final String PLAN = DETAILS + """
            TASK:
            7. Output strict JSON with ONLY these keys:
            {
              "agreedFormula": "...",
              "sixBuckets": { "serviceToday": "..." }
            }
            """;
    private static final String ALL = DETAILS + """
            TASK:
            8. Output strict JSON with the following structure:
            {
              "detectedConflicts": [ ],
              "agreedFormula": "..."
            }
            """;

    @Test
    void halfIsReadFromTheAnswerKeysNotFromTheDetails() {
        assertEquals("CORE", AiServiceImpl.halfOf(CORE).name());
        assertEquals("PLAN", AiServiceImpl.halfOf(PLAN).name());
        assertEquals("ALL", AiServiceImpl.halfOf(ALL).name());
        assertEquals("ALL", AiServiceImpl.halfOf("Ping: respond with PONG").name());
    }

    @Test
    void bothHalvesOfOneAnalysisShareAKey() {
        assertEquals(AiServiceImpl.runKey(7L, "VM-1", CORE), AiServiceImpl.runKey(7L, "VM-1", PLAN));
        assertNotEquals(AiServiceImpl.runKey(7L, "VM-1", CORE), AiServiceImpl.runKey(8L, "VM-1", PLAN));
        assertNotEquals(AiServiceImpl.runKey(7L, "VM-1", CORE), AiServiceImpl.runKey(7L, "VM-2", PLAN));
        assertNotEquals(AiServiceImpl.runKey(7L, "VM-1", CORE), AiServiceImpl.runKey(7L, "VM-1", PLAN.replace("Sample", "Someone else")));
        assertNull(AiServiceImpl.runKey(7L, "VM-1", "no task section here"));
    }

    @Test
    void thePlanHalfIsToldWhatTheCoreHalfDecided() {
        Map<String, Object> core = Map.of(
                "whatToDoToday", "No lightener today. Strand test first.",
                "detectedConflicts", List.of(Map.of("severity", "Critical", "title", "Henna with lightener", "action", "Suggest a strand test")));
        String linked = AiServiceImpl.withCoreHalf(PLAN, core);
        assertTrue(linked.startsWith(DETAILS));
        assertTrue(linked.contains("[Critical] Henna with lightener: Suggest a strand test"));
        assertTrue(linked.contains("- What to do today: No lightener today. Strand test first."));
        assertTrue(linked.indexOf("ALREADY DECIDED") < linked.lastIndexOf("\nTASK:"), "decisions come before the task");
        assertTrue(linked.endsWith(PLAN.substring(PLAN.lastIndexOf("\nTASK:"))), "the task and answer keys are unchanged");
        assertEquals("PLAN", AiServiceImpl.halfOf(linked).name());
    }

    @Test
    void anEmptyCoreHalfChangesNothing() {
        assertEquals(PLAN, AiServiceImpl.withCoreHalf(PLAN, Map.of()));
    }
}
