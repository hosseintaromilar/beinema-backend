package com.coupleai.coupleai.beinema.counseling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TurnInboxEventTest {
    @Test
    void duplicateEventKeyCannotProduceASecondMoment() {
        TurnInbox inbox = new TurnInbox();
        assertTrue(inbox.add(7L, null, "session:1:opened", "opened"));
        assertFalse(inbox.add(7L, null, "session:1:opened", "opened again"));
        assertEquals(1, inbox.peek(7L).size());
        inbox.processed(7L, null, inbox.peek(7L));
        assertFalse(inbox.add(7L, null, "session:1:opened", "opened again"));
    }
}
