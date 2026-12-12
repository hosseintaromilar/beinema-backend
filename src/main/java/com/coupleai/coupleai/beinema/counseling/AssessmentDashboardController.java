package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Security.CurrentUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assessments")
@RequiredArgsConstructor
public class AssessmentDashboardController {
    private final AssessmentService service;
    private final CurrentUserService currentUser;

    @GetMapping("/me")
    public List<Map<String, Object>> mine() {
        return service.dashboard(currentUser.getCurrentUser());
    }
}
