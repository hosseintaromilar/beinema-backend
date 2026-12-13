package com.coupleai.coupleai.beinema.counseling;

/** Tracks the professional objective across turns, rather than advancing by the clock alone. */
final class ProfessionalPathMonitor {
    private ProfessionalPathMonitor() {}

    static void apply(CounselingSnapshot snapshot, DirectorDecision decision, Long decisionId) {
        CounselingSnapshot.SessionPlan plan = snapshot.sessionPlan;
        if (plan == null || plan.steps == null || plan.steps.isEmpty()) return;
        if (!decision.professionalPathReported) return;
        if (decisionId != null && decisionId.equals(plan.checkedAfterDecision)) return;
        plan.checkedAfterDecision = decisionId;

        if (!"NONE".equals(decision.safetyLevel) || !"NONE".equals(snapshot.safety.level)) {
            plan.pathStatus = "SAFETY_OVERRIDE";
            plan.pathReason = "Safety takes precedence over the session plan.";
            return;
        }
        if (plan.activeStep >= plan.steps.size()) {
            plan.pathStatus = "COMPLETED";
            return;
        }
        String outcome = decision.planStepOutcome;
        boolean hasEvidence = decision.planStepEvidence != null && !decision.planStepEvidence.isBlank();
        if ("COMPLETED".equals(outcome) && hasEvidence) {
            plan.steps.get(plan.activeStep).status = "COMPLETED";
            plan.activeStep++;
            plan.turnsWithoutProgress = 0;
            plan.pathStatus = plan.activeStep >= plan.steps.size() ? "COMPLETED" : "ON_TRACK";
            plan.pathReason = decision.planStepEvidence;
        } else if ("PROGRESSED".equals(outcome) && hasEvidence) {
            plan.steps.get(plan.activeStep).status = "ACTIVE";
            plan.turnsWithoutProgress = 0;
            plan.pathStatus = "ON_TRACK";
            plan.pathReason = decision.planStepEvidence;
        } else if ("REPLAN".equals(outcome) && hasEvidence) {
            plan.pathStatus = "REPLAN_REQUIRED";
            plan.pathReason = decision.planStepEvidence;
        } else if ("BLOCKED".equals(outcome) && hasEvidence) {
            plan.turnsWithoutProgress++;
            plan.pathStatus = "OFF_TRACK";
            plan.pathReason = decision.planStepEvidence;
        } else if ("TANGENT".equals(outcome) && hasEvidence) {
            plan.turnsWithoutProgress++;
            plan.pathStatus = "DRIFTING";
            plan.pathReason = decision.planStepEvidence;
        } else {
            plan.turnsWithoutProgress++;
            plan.pathStatus = plan.turnsWithoutProgress >= 3 ? "STALLED" : "ON_TRACK";
            plan.pathReason = plan.turnsWithoutProgress >= 3
                    ? "No evidenced progress on the active objective for three decisions." : "";
        }
    }
}
