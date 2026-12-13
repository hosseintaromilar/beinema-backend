package com.coupleai.coupleai.beinema.counseling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.coupleai.coupleai.beinema.Entity.AssessmentAssignment;
import com.coupleai.coupleai.beinema.Entity.ChatRoom;
import com.coupleai.coupleai.beinema.Entity.ChatRoomParticipant;
import com.coupleai.coupleai.beinema.Entity.User;
import com.coupleai.coupleai.beinema.Repository.AssessmentAssignmentRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomAgentRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomParticipantRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssessmentBankTest {
    private final AssessmentCatalog catalog = new AssessmentCatalog(new ObjectMapper());

    @Test
    void jointReadyIsSignalledOnlyForTheCompletionThatMakesBothResultsAvailable() throws Exception {
        var assignmentRepo = mock(AssessmentAssignmentRepository.class);
        var roomRepo = mock(ChatRoomRepository.class);
        var participantRepo = mock(ChatRoomParticipantRepository.class);
        var agentRepo = mock(ChatRoomAgentRepository.class);
        var config = mock(CounselingConfig.class);
        var mapper = new ObjectMapper();
        var service = new AssessmentService(catalog, assignmentRepo, roomRepo, participantRepo, agentRepo, config, mapper);
        ReflectionTestUtils.setField(service, "enabled", true);
        var room = mock(ChatRoom.class);
        var owner = mock(User.class);
        var member = mock(User.class);
        when(owner.getId()).thenReturn(10L);
        when(member.getId()).thenReturn(20L);
        var ownerSeat = mock(ChatRoomParticipant.class);
        var memberSeat = mock(ChatRoomParticipant.class);
        when(ownerSeat.isActiveMember()).thenReturn(true);
        when(memberSeat.isActiveMember()).thenReturn(true);
        when(ownerSeat.getUser()).thenReturn(owner);
        when(memberSeat.getUser()).thenReturn(member);
        when(roomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(roomRepo.lockForReceipt(1L)).thenReturn(Optional.of(room));
        when(participantRepo.findAllByChatRoom(room)).thenReturn(List.of(ownerSeat, memberSeat));
        when(participantRepo.findByChatRoomAndUser(room, member)).thenReturn(Optional.of(memberSeat));
        when(agentRepo.findActiveAgentBotIds(1L)).thenReturn(List.of("elika"));
        when(config.isKitWorkflow("elika")).thenReturn(true);

        var definition = catalog.find("beinema_communication12").orElseThrow();
        Map<String, Object> answers = new LinkedHashMap<>();
        for (var item : definition.items()) answers.put(item.id(), Map.of("value", 3));
        String definitionJson = mapper.writeValueAsString(definition);
        AssessmentAssignment first = new AssessmentAssignment();
        first.setChatRoomId(1L); first.setUserId(10L); first.setAssessmentId(definition.id());
        first.setStatus("COMPLETED"); first.setDefinitionJson(definitionJson);
        first.setDefinitionVersion(definition.version()); first.setScoringVersion(definition.scoringVersion());
        first.setResponsesJson(mapper.writeValueAsString(answers));
        AssessmentAssignment second = new AssessmentAssignment();
        second.setPublicId("member-assignment"); second.setChatRoomId(1L); second.setUserId(20L);
        second.setAssessmentId(definition.id()); second.setStatus("IN_PROGRESS");
        second.setDefinitionJson(definitionJson); second.setDefinitionVersion(definition.version());
        second.setScoringVersion(definition.scoringVersion()); second.setResponsesJson(mapper.writeValueAsString(answers));
        when(assignmentRepo.findByPublicIdForUpdate("member-assignment")).thenReturn(Optional.of(second));
        when(assignmentRepo.findByPublicId("member-assignment")).thenReturn(Optional.of(second));
        when(assignmentRepo.findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(1L, definition.id()))
                .thenReturn(List.of(first, second));

        assertTrue(service.complete(1L, "member-assignment", member).jointReadyNow());
        assertFalse(service.complete(1L, "member-assignment", member).jointReadyNow());
    }

    @Test
    void catalogHasThreeCompleteDistinctDefinitions() {
        assertEquals(3, catalog.all().size());
        assertEquals(50, catalog.find("ipip50").orElseThrow().items().size());
        assertEquals(40, catalog.find("beinema_expectations40").orElseThrow().items().size());
        assertEquals(12, catalog.find("beinema_communication12").orElseThrow().items().size());
        for (String domain : new String[]{"E", "A", "C", "S", "I"}) {
            assertEquals(10, catalog.find("ipip50").orElseThrow().items().stream()
                    .filter(item -> item.domain().equals(domain)).count());
        }
    }

    @SuppressWarnings("unchecked")
    private static Double mean(Map<String, Object> result, String domain) {
        var domains = (Map<String, Map<String, Object>>) result.get("domains");
        return (Double) domains.get(domain).get("mean");
    }

    @Test
    void ipipReverseScoringAndMissingAnswers() {
        var definition = catalog.find("ipip50").orElseThrow();
        Map<String, Object> allNeutral = new LinkedHashMap<>();
        Map<String, Object> keyedHigh = new LinkedHashMap<>();
        for (var item : definition.items()) {
            allNeutral.put(item.id(), Map.of("value", 3));
            keyedHigh.put(item.id(), Map.of("value", item.reverse() ? 1 : 5));
        }
        for (String domain : new String[]{"E", "A", "C", "S", "I"}) {
            assertEquals(3.0, mean(AssessmentService.personalResult(definition, allNeutral), domain));
            assertEquals(5.0, mean(AssessmentService.personalResult(definition, keyedHigh), domain));
        }
        keyedHigh.put("IP04", Map.of("value", 5));
        assertNull(mean(AssessmentService.personalResult(definition, Map.of()), "S"));
        assertEquals(4.6, mean(AssessmentService.personalResult(definition, keyedHigh), "S"), 0.0001);
    }

    @Test
    void communicationRequiresAllThreeAnswersPerDomain() {
        var definition = catalog.find("beinema_communication12").orElseThrow();
        Map<String, Object> answers = new LinkedHashMap<>();
        for (var item : definition.items()) answers.put(item.id(), Map.of("value", 3));
        assertEquals(3.0, mean(AssessmentService.personalResult(definition, answers), "گفت‌وگو"));
        answers.put("CO01", Map.of("value", "NA"));
        assertNull(mean(AssessmentService.personalResult(definition, answers), "گفت‌وگو"));
    }

    @Test
    void jointSummaryRequiresBothCompletedAnswersAndExcludesSensitiveItems() throws Exception {
        var assignmentRepo = mock(AssessmentAssignmentRepository.class);
        var roomRepo = mock(ChatRoomRepository.class);
        var participantRepo = mock(ChatRoomParticipantRepository.class);
        var agentRepo = mock(ChatRoomAgentRepository.class);
        var config = mock(CounselingConfig.class);
        var mapper = new ObjectMapper();
        var service = new AssessmentService(catalog, assignmentRepo, roomRepo, participantRepo, agentRepo, config, mapper);
        ReflectionTestUtils.setField(service, "enabled", true);
        var room = mock(ChatRoom.class);
        var firstUser = mock(User.class);
        var secondUser = mock(User.class);
        when(firstUser.getId()).thenReturn(10L);
        when(secondUser.getId()).thenReturn(20L);
        var firstParticipant = mock(ChatRoomParticipant.class);
        var secondParticipant = mock(ChatRoomParticipant.class);
        when(firstParticipant.isActiveMember()).thenReturn(true);
        when(secondParticipant.isActiveMember()).thenReturn(true);
        when(firstParticipant.getUser()).thenReturn(firstUser);
        when(secondParticipant.getUser()).thenReturn(secondUser);
        when(agentRepo.findActiveAgentBotIds(1L)).thenReturn(List.of("elika"));
        when(config.isKitWorkflow("elika")).thenReturn(true);
        when(roomRepo.findById(1L)).thenReturn(Optional.of(room));
        when(participantRepo.findByChatRoomAndUser(room, firstUser)).thenReturn(Optional.of(firstParticipant));
        when(participantRepo.findAllByChatRoom(room)).thenReturn(List.of(firstParticipant, secondParticipant));

        Map<String, Object> one = new LinkedHashMap<>();
        Map<String, Object> two = new LinkedHashMap<>();
        for (var item : catalog.find("beinema_expectations40").orElseThrow().items()) {
            one.put(item.id(), Map.of("value", 1, "importance", 3));
            two.put(item.id(), Map.of("value", 5));
        }
        AssessmentAssignment a = new AssessmentAssignment();
        a.setUserId(10L); a.setStatus("COMPLETED"); a.setResponsesJson(mapper.writeValueAsString(one));
        AssessmentAssignment b = new AssessmentAssignment();
        b.setUserId(20L); b.setStatus("COMPLETED"); b.setResponsesJson(mapper.writeValueAsString(two));
        String definition = mapper.writeValueAsString(catalog.find("beinema_expectations40").orElseThrow());
        a.setDefinitionJson(definition); b.setDefinitionJson(definition);
        a.setDefinitionVersion("fa-IR-draft-1"); b.setDefinitionVersion("fa-IR-draft-1");
        a.setScoringVersion(1); b.setScoringVersion(1);
        when(assignmentRepo.findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(1L, "beinema_expectations40"))
                .thenReturn(List.of(a, b));
        b.setStatus("IN_PROGRESS");
        assertTrue(service.sharedSummary(1L, "beinema_expectations40", firstUser).isEmpty());
        b.setStatus("COMPLETED");
        var summary = service.sharedSummary(1L, "beinema_expectations40", firstUser).orElseThrow();
        var items = (List<Map<String, Object>>) summary.get("items");
        assertEquals(38, items.size());
        assertFalse(items.stream().anyMatch(item -> "EX08".equals(item.get("id")) || "EX24".equals(item.get("id"))));
        assertEquals("PROMINENT", items.get(0).get("category"));
        assertEquals(true, items.get(0).get("priority"));
        assertThrows(com.coupleai.coupleai.beinema.Exception.QuestionAnswerException.class,
                () -> service.sharedSummary(1L, "beinema_expectations40", mock(User.class)));
        b.setStatus("WITHDRAWN");
        assertTrue(service.sharedSummary(1L, "beinema_expectations40", firstUser).isEmpty());
        b.setStatus("COMPLETED");
        AssessmentAssignment newerWithdrawn = new AssessmentAssignment();
        newerWithdrawn.setUserId(20L);
        newerWithdrawn.setStatus("WITHDRAWN");
        when(assignmentRepo.findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(1L, "beinema_expectations40"))
                .thenReturn(List.of(a, newerWithdrawn, b));
        assertTrue(service.sharedSummary(1L, "beinema_expectations40", firstUser).isEmpty());
        a.setStatus("WITHDRAWN");
        assertTrue(service.forDirector(1L).contains("beinema_expectations40 | "
                + catalog.find("beinema_expectations40").orElseThrow().title() + " | NOT_GIVEN"));
    }
}
