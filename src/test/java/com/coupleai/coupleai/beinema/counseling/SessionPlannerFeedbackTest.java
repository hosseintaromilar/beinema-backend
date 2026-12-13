package com.coupleai.coupleai.beinema.counseling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionPlannerFeedbackTest {
    @Test
    void correctionReplansOnceAfterTheDecisionThatHeardIt() {
        CounselingSnapshot snapshot = new CounselingSnapshot();
        CounselingSnapshot.SessionPlan plan = new CounselingSnapshot.SessionPlan();
        CounselingSnapshot.Move move = new CounselingSnapshot.Move();
        move.decision = 42L;
        snapshot.lastMoves.add(move);
        snapshot.lastAnalysisKinds.add("WANT_CHANGE");

        assertTrue(SessionPlanner.replanAfterFeedback(snapshot, plan));
        plan.madeAfterDecision = 42L;
        assertFalse(SessionPlanner.replanAfterFeedback(snapshot, plan));
    }

    @Test
    void failedMoveReplansButOrdinaryAnswerDoesNot() {
        CounselingSnapshot snapshot = new CounselingSnapshot();
        CounselingSnapshot.SessionPlan plan = new CounselingSnapshot.SessionPlan();
        CounselingSnapshot.Move move = new CounselingSnapshot.Move();
        move.decision = 9L;
        snapshot.lastMoves.add(move);
        assertFalse(SessionPlanner.replanAfterFeedback(snapshot, plan));
        move.effect = "UNHELPFUL";
        assertTrue(SessionPlanner.replanAfterFeedback(snapshot, plan));
    }
}
