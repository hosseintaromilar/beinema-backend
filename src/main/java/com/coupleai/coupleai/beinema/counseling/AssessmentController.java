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
        return service.complete(chatRoomId, assignmentId, currentUser.getCurrentUser());
    }

    @PostMapping("/{assignmentId}/consent")
    public Map<String, Object> consent(@PathVariable Long chatRoomId, @PathVariable String assignmentId,
                                       @RequestBody Map<String, Boolean> body) {
        return service.consent(chatRoomId, assignmentId, Boolean.TRUE.equals(body.get("share")), currentUser.getCurrentUser());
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
