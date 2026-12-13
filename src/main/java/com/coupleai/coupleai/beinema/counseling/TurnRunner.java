package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.chat.RoomTurnLock;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Runs a counselor turn in the background, in line with the room's other turns (used after an answer). */
@Service
@RequiredArgsConstructor
public class TurnRunner {

    private static final Logger log = LoggerFactory.getLogger(TurnRunner.class);

    private final TurnOrchestrator orchestrator;
    private final RoomTurnLock roomTurnLock;
    private final TurnInbox inbox;
    private final com.coupleai.coupleai.beinema.Repository.CounselingEventRepository events;
    private final com.coupleai.coupleai.beinema.Repository.ChatRoomRepository rooms;

    /** A crash after storing an event cannot leave it stranded in a process-local queue. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000)
    public void recoverPendingEvents() {
        for (Long roomId : events.findPendingRoomIds()) {
            var room = rooms.findById(roomId).orElse(null);
            if (room == null || room.getStatus() == com.coupleai.coupleai.beinema.Enum.ChatRoomStatus.ENDED) {
                inbox.processed(roomId, null, inbox.peek(roomId));
                continue;
            }
            runAsync(roomId);
        }
    }

    /**
     * A moment of the session (it opened, a partner entered): the note waits in
     * the inbox and the director decides what the counselor says, as in any turn.
     */
    public void momentAsync(Long roomId, String note) {
        momentAsync(roomId, java.util.UUID.randomUUID().toString(), note);
    }

    public void momentAsync(Long roomId, String eventKey, String note) {
        if (roomId == null || note == null || note.isBlank()) {
            return;
        }
        if (inbox.add(roomId, null, eventKey, note)) runAsync(roomId);
    }

    public void runAsync(Long roomId) {
        if (roomId == null) {
            return;
        }
        Thread thread = new Thread(() -> {
            String key = CounselingConfig.lockKey(roomId);
            roomTurnLock.lock(key);
            try {
                TurnOrchestrator.Outcome outcome = orchestrator.runTurn(roomId);
                orchestrator.deliverRemaining(outcome);
            } catch (Exception exception) {
                log.warn("Background counselor turn failed in room {}", roomId, exception);
            } finally {
                roomTurnLock.unlock(key);
            }
        }, "beinema-turn-" + roomId);
        thread.setDaemon(true);
        thread.start();
    }
}
