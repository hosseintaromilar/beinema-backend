package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Entity.CounselingEvent;
import com.coupleai.coupleai.beinema.Repository.CounselingEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Notes that belong to a partner message but are not part of its text: the
 * platform notes ([SYSTEM | SESSION] PAUSE_EXPIRED ...) and the neutral reading
 * of an attached file. They wait here until the turn that decides about that
 * message has been stored, so a failed turn does not lose them.
 *
 * A note without a message is a moment of the session (it opened, a partner
 * entered it): it makes a turn of its own even when nobody wrote.
 */
@Component
public class TurnInbox {

    public record Note(Long eventId, Long messageId, String text) {
        public Note(Long messageId, String text) {
            this(null, messageId, text);
        }
    }

    /** Tests without Spring use the in-memory fallback; the application persists events. */
    @Autowired(required = false)
    private CounselingEventRepository repository;

    private final Map<Long, List<Note>> notes = new ConcurrentHashMap<>();
    private final Map<Long, java.util.Set<String>> keys = new ConcurrentHashMap<>();

    public void add(Long roomId, Long messageId, String text) {
        add(roomId, messageId, java.util.UUID.randomUUID().toString(), text);
    }

    /** Returns false for a duplicate key, including an event already processed. */
    public boolean add(Long roomId, Long messageId, String eventKey, String text) {
        if (roomId == null || text == null || text.isBlank()) {
            return false;
        }
        String key = eventKey == null || eventKey.isBlank() ? java.util.UUID.randomUUID().toString() : eventKey;
        if (repository != null) {
            if (repository.findByChatRoomIdAndEventKey(roomId, key).isPresent()) return false;
            CounselingEvent event = new CounselingEvent();
            event.setChatRoomId(roomId);
            event.setEventKey(key);
            event.setMessageId(messageId);
            event.setNote(text.trim());
            try {
                repository.saveAndFlush(event);
                return true;
            } catch (DataIntegrityViolationException duplicate) {
                if (repository.findByChatRoomIdAndEventKey(roomId, key).isPresent()) return false;
                throw duplicate;
            }
        }
        notes.computeIfAbsent(roomId, ignored -> new ArrayList<>());
        synchronized (notes.get(roomId)) {
            var known = keys.computeIfAbsent(roomId, ignored -> new java.util.HashSet<>());
            if (!known.add(key)) return false;
            notes.get(roomId).add(new Note(messageId, text.trim()));
        }
        return true;
    }

    public List<Note> peek(Long roomId) {
        if (repository != null) {
            return repository.findByChatRoomIdAndProcessedAtIsNullOrderByIdAsc(roomId).stream()
                    .map(event -> new Note(event.getId(), event.getMessageId(), event.getNote())).toList();
        }
        List<Note> list = notes.get(roomId);
        if (list == null) {
            return List.of();
        }
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    /**
     * Forgets what the finished turn has seen and the notes of messages up to and
     * including the processed one. A moment that arrived while the turn ran stays.
     */
    public void processed(Long roomId, Long upToMessageId, List<Note> seen) {
        if (repository != null) {
            java.util.Set<Long> seenIds = seen == null ? java.util.Set.of() : seen.stream()
                    .map(Note::eventId).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
            var pending = repository.findByChatRoomIdAndProcessedAtIsNullOrderByIdAsc(roomId);
            var completed = pending.stream().filter(event -> seenIds.contains(event.getId())
                    || (upToMessageId != null && event.getMessageId() != null
                    && event.getMessageId() <= upToMessageId)).toList();
            if (!completed.isEmpty()) {
                var now = java.time.LocalDateTime.now();
                completed.forEach(event -> event.setProcessedAt(now));
                repository.saveAll(completed);
            }
            return;
        }
        List<Note> list = notes.get(roomId);
        if (list == null) {
            return;
        }
        synchronized (list) {
            if (seen != null) {
                list.removeAll(seen);
            }
            if (upToMessageId != null) {
                list.removeIf(note -> note.messageId() != null && note.messageId() <= upToMessageId);
            }
        }
    }
}
