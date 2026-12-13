package com.coupleai.coupleai.beinema.counseling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProfessionalPathMonitorTest {
    private CounselingSnapshot snapshot() {
        CounselingSnapshot snapshot = new CounselingSnapshot();
        snapshot.sessionPlan = new CounselingSnapshot.SessionPlan();
        snapshot.sessionPlan.steps.add(new CounselingSnapshot.Step());
        snapshot.sessionPlan.steps.add(new CounselingSnapshot.Step());
        return snapshot;
    }

    @Test
    void advancesOnlyWithEvidenceAndKeepsLaterStepActive() {
        CounselingSnapshot snapshot = snapshot();
        DirectorDecision decision = new DirectorDecision();
        decision.professionalPathReported = true;
        decision.planStepOutcome = "COMPLETED";
        ProfessionalPathMonitor.apply(snapshot, decision, 1L);
        assertEquals(0, snapshot.sessionPlan.activeStep);
        decision.planStepEvidence = "Both people gave their own view of the same issue.";
        ProfessionalPathMonitor.apply(snapshot, decision, 2L);
        assertEquals(1, snapshot.sessionPlan.activeStep);
        assertEquals("COMPLETED", snapshot.sessionPlan.steps.get(0).status);
        assertEquals("ON_TRACK", snapshot.sessionPlan.pathStatus);
    }

    @Test
    void marksStalledAfterThreeUnproductiveTurnsAndRequestsReplanWhenBlocked() {
        CounselingSnapshot snapshot = snapshot();
        DirectorDecision decision = new DirectorDecision();
        decision.professionalPathReported = true;
        for (long id = 1; id <= 3; id++) ProfessionalPathMonitor.apply(snapshot, decision, id);
        assertEquals("STALLED", snapshot.sessionPlan.pathStatus);
        decision.planStepOutcome = "BLOCKED";
        decision.planStepEvidence = "The user rejected this objective.";
        ProfessionalPathMonitor.apply(snapshot, decision, 4L);
        assertEquals("OFF_TRACK", snapshot.sessionPlan.pathStatus);
    }

    @Test
    void keepsOlderWorkflowsUnaffected() {
        CounselingSnapshot snapshot = snapshot();
        ProfessionalPathMonitor.apply(snapshot, new DirectorDecision(), 1L);
        assertEquals(0, snapshot.sessionPlan.turnsWithoutProgress);
    }
}
