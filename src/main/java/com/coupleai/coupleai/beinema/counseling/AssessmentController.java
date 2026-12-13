package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Security.CurrentUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** A member can only read or change their own assignment. */
@RestController
@RequestMapping("/api/chat-rooms/{chatRoomId}/assessments")
@RequiredArgsConstructor
public class AssessmentController {
    private final AssessmentService service;
    private final CurrentUserService currentUser;
    private final TurnRunner turnRunner;
    private final com.coupleai.coupleai.beinema.Repository.ChatRoomRepository rooms;

    @GetMapping
    public List<Map<String, Object>> catalog(@PathVariable Long chatRoomId) {
        return service.catalog(chatRoomId, currentUser.getCurrentUser());
    }

    @GetMapping("/{assignmentId}")
    public Map<String, Object> view(@PathVariable Long chatRoomId, @PathVariable String assignmentId) {
        return service.view(chatRoomId, assignmentId, currentUser.getCurrentUser());
    }

    @PutMapping("/{assignmentId}/responses/{itemId}")
    public Map<String, Object> save(@PathVariable Long chatRoomId, @PathVariable String assignmentId,
                                    @PathVariable String itemId, @RequestBody Map<String, Object> answer) {
        return service.save(chatRoomId, assignmentId, itemId, answer, currentUser.getCurrentUser());
    }

    @PostMapping("/{assignmentId}/complete")
    public Map<String, Object> complete(@PathVariable Long chatRoomId, @PathVariable String assignmentId) {
        var completed = service.complete(chatRoomId, assignmentId, currentUser.getCurrentUser());
        if (completed.jointReadyNow() && rooms.findById(chatRoomId).filter(room -> room.getSessionStartedAt() != null
                && !Boolean.FALSE.equals(room.getSessionActive()) && room.getSessionPausedAt() == null).isPresent()) {
            turnRunner.momentAsync(chatRoomId, "assessment:" + assignmentId + ":joint-ready",
                    "ASSESSMENT_JOINT_READY id=" + completed.assessmentId()
                    + "; use the current [ASSESSMENT_BANK] joint_summary, not earlier completion guesses");
        }
        return completed.view();
    }

    @DeleteMapping("/{assignmentId}")
    public void withdraw(@PathVariable Long chatRoomId, @PathVariable String assignmentId) {
        service.withdraw(chatRoomId, assignmentId, currentUser.getCurrentUser());
    }

    @GetMapping("/shared/{assessmentId}")
    public Map<String, Object> shared(@PathVariable Long chatRoomId, @PathVariable String assessmentId) {
        return service.sharedSummary(chatRoomId, assessmentId, currentUser.getCurrentUser())
                .orElse(Map.of("status", "NOT_SHARED"));
    }
}
