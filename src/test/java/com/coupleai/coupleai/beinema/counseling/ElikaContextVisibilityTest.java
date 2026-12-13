package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Entity.ClientIntent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

class ElikaContextVisibilityTest {
    private static TurnMaterial.Partner partner(String role, long id) {
        return new TurnMaterial.Partner(role, id, role, "PRESENT");
    }

    @Test
    void soloMemoryAndPrivateInterpretationDoNotBecomeSharedOnPartnerEntry() {
        CounselingSnapshot solo = new CounselingSnapshot();
        solo.visibilityScope = "SOLO:11";
        solo.known.add("private account of the relationship");
        var couple = List.of(partner("OWNER", 11), partner("MEMBER", 22));

        CounselingSnapshot visible = TurnMaterialLoader.visibleSnapshot(solo, couple);
        assertFalse(visible.known.contains("private account of the relationship"));
        assertEquals("SHARED", visible.visibilityScope);

        ClientIntent privateOwner = intent(11, "PRIVATE");
        ClientIntent oldUnscoped = intent(22, null);
        ClientIntent shared = intent(22, "SHARED");
        assertEquals(List.of(shared), TurnMaterialLoader.visibleIntents(
                List.of(privateOwner, oldUnscoped, shared), couple));
        assertEquals(List.of(privateOwner, shared), TurnMaterialLoader.visibleIntents(
                List.of(privateOwner, oldUnscoped, shared), List.of(partner("OWNER", 11))));
    }

    @Test
    void alreadySharedMemoryStaysAvailableToTheCouple() {
        CounselingSnapshot shared = new CounselingSnapshot();
        shared.visibilityScope = "SHARED";
        assertSame(shared, TurnMaterialLoader.visibleSnapshot(shared,
                List.of(partner("OWNER", 11), partner("MEMBER", 22))));
    }

    private static ClientIntent intent(long user, String visibility) {
        ClientIntent intent = new ClientIntent();
        intent.setParticipantUserId(user);
        intent.setVisibility(visibility);
        return intent;
    }
}
