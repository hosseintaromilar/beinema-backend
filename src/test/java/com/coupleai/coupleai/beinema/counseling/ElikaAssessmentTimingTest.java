package com.coupleai.coupleai.beinema.counseling;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ElikaAssessmentTimingTest {
    @Test
    void leavesTimeToInterpretLegacyQuestionnaire() {
        assertEquals(ElikaKit.test("GOALS").orElseThrow().minutes() + 5,
                ElikaAssessmentTiming.minimumMinutes("GOALS", null));
    }

    @Test
    void longPersonalityQuestionnaireIsNotStartedInLastMinutes() {
        var catalog = new AssessmentCatalog(new ObjectMapper());
        var bank = mock(AssessmentService.class);
        when(bank.enabled()).thenReturn(true);
        when(bank.definitionForDecision("ipip50")).thenReturn(catalog.find("ipip50"));
        assertTrue(ElikaAssessmentTiming.minimumMinutes("ipip50", bank) > 10);
        assertEquals(0, ElikaAssessmentTiming.minimumMinutes("DOSSIER", bank));
    }
}
