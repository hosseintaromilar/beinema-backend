package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.governance.KitMarkers;
import com.coupleai.coupleai.beinema.governance.ReplySegments;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElikaCardDeliveryTest {
    @Test
    void everyPrivateAssessmentCardPrecedesTheClaimThatItWasSent() {
        var spoken = new TurnOrchestrator.TextItem(new ReplySegments.Segment("فرستادم", 0), false);
        var first = new TurnOrchestrator.CardItem(KitMarkers.content(KitMarkers.ASSESSMENT, "first-id", "اول"), 1L);
        var second = new TurnOrchestrator.CardItem(KitMarkers.content(KitMarkers.ASSESSMENT, "second-id", "دوم"), 2L);

        assertEquals(List.of(first, second, spoken),
                TurnOrchestrator.kitTestCardsFirst(List.of(spoken, first, second)));
    }

    @Test
    void noNewCardCannotLeaveAClaimOfSuccessfulDelivery() {
        var spoken = new TurnOrchestrator.TextItem(new ReplySegments.Segment("فرستادم", 0), false);
        assertTrue(TurnOrchestrator.kitTestCardsFirst(List.of(spoken)).isEmpty());
    }
}
