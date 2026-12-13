package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Security.CurrentUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/chat-rooms/{roomId}/cognitive-profile")
@RequiredArgsConstructor
public class CognitiveProfileController {
    private final CognitiveProfileService service;
    private final CurrentUserService currentUser;

    @GetMapping
    public Map<String, Object> view(@PathVariable Long roomId) {
        return service.view(roomId, currentUser.getCurrentUser());
    }
}
