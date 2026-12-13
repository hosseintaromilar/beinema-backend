package com.coupleai.coupleai.beinema.chat;

import com.coupleai.coupleai.beinema.billing.SessionBillingService;
import com.coupleai.coupleai.beinema.files.ChatFileService;
import com.coupleai.coupleai.beinema.insight.RelationshipInsightService;
import com.coupleai.coupleai.beinema.metis.MetisService;
import com.coupleai.coupleai.beinema.session.SessionLifecycleService;

import com.coupleai.coupleai.beinema.DTO.ChatRoom.*;
import com.coupleai.coupleai.beinema.Entity.*;
import com.coupleai.coupleai.beinema.Enum.AgentStatus;
import com.coupleai.coupleai.beinema.Enum.ChatRoomStatus;
import com.coupleai.coupleai.beinema.Enum.MessageSenderType;
import com.coupleai.coupleai.beinema.Enum.MessageStatus;
import com.coupleai.coupleai.beinema.Enum.ParticipantRole;
import com.coupleai.coupleai.beinema.Repository.*;
import com.coupleai.coupleai.beinema.governance.ParticipationPauseService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional
public class ChatRoomService {

    private final ChatRoomRepository chatRoomRepository;

    private final ChatRoomParticipantRepository
            participantRepository;

    private final ChatRoomAgentRepository
            chatRoomAgentRepository;

    private final AgentRepository agentRepository;

    private final UserRepository userRepository;
    private final MessageRepository messageRepository;
    private final ChatRoomInvitationRepository invitationRepository;
    private final ChatRealtimeService chatRealtimeService;
    private final MetisService metisService;
    private final com.coupleai.coupleai.beinema.ai.AiHealth aiHealth;
    private final ChatRoomEventHub chatRoomEventHub;
    private final SessionBillingService sessionBillingService;
    private final RelationshipInsightRepository relationshipInsightRepository;
    private final com.coupleai.coupleai.beinema.mirror.MirrorReportRepository mirrorReportRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.coupleai.coupleai.beinema.mirror.MirrorReadRepository mirrorReadRepository;
    private final com.coupleai.coupleai.beinema.teach.TeachCardRepository teachCardRepository;
    private final RelationshipInsightService relationshipInsightService;
    private final ParticipationPauseService participationPauseService;
    private final AgentAccessRepository agentAccessRepository;
    private final GovernanceLogRepository governanceLogRepository;
    private final EntityManager entityManager;
    private final ChatFileService chatFileService;
    private final com.coupleai.coupleai.beinema.lock.RoomLockService roomLockService;
    private final SessionLifecycleService sessionLifecycleService;
    private final com.coupleai.coupleai.beinema.Repository.SessionSummaryRepository sessionSummaryRepository;
    private final com.coupleai.coupleai.beinema.Repository.SessionParticipantSummaryRepository sessionParticipantSummaryRepository;
    private final com.coupleai.coupleai.beinema.Repository.CounselingStateRepository counselingStateRepository;
    private final com.coupleai.coupleai.beinema.Repository.CounselingEventRepository counselingEventRepository;
    private final com.coupleai.coupleai.beinema.Repository.CognitiveFindingRepository cognitiveFindingRepository;
    private final com.coupleai.coupleai.beinema.Repository.ClientIntentRepository clientIntentRepository;
    private final com.coupleai.coupleai.beinema.Repository.ClarifyingQuestionRepository clarifyingQuestionRepository;
    private final com.coupleai.coupleai.beinema.Repository.DirectorDecisionRecordRepository directorDecisionRecordRepository;
    private final com.coupleai.coupleai.beinema.Repository.CoupleTestRepository coupleTestRepository;
    private final com.coupleai.coupleai.beinema.Repository.AssessmentAssignmentRepository assessmentAssignments;
    private final com.coupleai.coupleai.beinema.Repository.FinanceCardRepository financeCardRepository;

    /** The market reports made in a conversation go with it (optional, so tests need not wire it). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.coupleai.coupleai.beinema.market.MarketReportService marketReportService;

    /** A conversation's budget book goes with it (optional, so tests need not wire it). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.coupleai.coupleai.beinema.budget.BudgetService budgetService;
    private final com.coupleai.coupleai.beinema.Repository.SessionMemoryRepository sessionMemoryRepository;
    private final com.coupleai.coupleai.beinema.Repository.ServiceFeedbackRepository serviceFeedbackRepository;
    private final com.coupleai.coupleai.beinema.Repository.PersonMilestoneRepository personMilestoneRepository;
    private final com.coupleai.coupleai.beinema.Repository.SessionEndCheckRepository sessionEndCheckRepository;
    private final com.coupleai.coupleai.beinema.safety.SafetyEventRepository safetyEventRepository;
    private final com.coupleai.coupleai.beinema.ai.AiSessionPauseRepository aiSessionPauseRepository;
    private final com.coupleai.coupleai.beinema.Repository.DeletionLogRepository deletionLogRepository;
    private final com.coupleai.coupleai.beinema.counseling.CounselorStateService counselorStateService;
    private final com.coupleai.coupleai.beinema.Security.CurrentUserService currentUserService;


    public ChatRoomResponse createChatRoom(
            String email,
            CreateChatRoomRequest request
    ) {

        User user = userRepository

                .findByEmail(email)

                .orElseThrow(() ->
                        new RuntimeException(
                                "User not found"
                        )
                );

        if (request == null || !Boolean.TRUE.equals(request.getRulesAccepted())) {
            throw new IllegalArgumentException("برای ساختن گروه، قوانین گروه و چارچوب جلسه را بپذیر.");
        }


        Agent agent = agentRepository

                .findById(request.getAgentId())

                .orElseThrow(() ->
                        new RuntimeException(
                                "Agent not found"
                        )
                );


        if (
                agent.getStatus() != AgentStatus.ACTIVE
        ) {

            throw new IllegalArgumentException(
                    "این مشاور فعلاً در دسترس نیست."
            );

        }


        String title = request.getTitle();


        if (
                title == null ||
                        title.isBlank()
        ) {

            title = "گفتگوی جدید";

        }

        // the first session opens with the conversation: a free one, or credit for one
        sessionBillingService.requireCanStart(user, user);
        if (aiHealth.down()) {
            // no half-made room: it is made when the service is back
            throw new com.coupleai.coupleai.beinema.ai.AiUnavailableException();
        }


        /*
         * =====================================================
         * 1. ساخت Conversation در Metis
         * =====================================================
         *
         * هنوز ChatRoom را save نکرده‌ایم.
         *
         * اگر Metis خطا بدهد، اصلاً ChatRoom ساخته نمی‌شود.
         * موجودی قبل از این فراخوانی چک شده تا گفتگوی بی‌استفاده ساخته نشود.
         */

        com.coupleai.coupleai.beinema.DTO.metis.MetisConversationResponse metisConversation;
        try {
            metisConversation = metisService.createConversation(agent.getAiBotId(), user);
        } catch (RuntimeException failure) {
            if (com.coupleai.coupleai.beinema.ai.AiError.of(failure).outage()) {
                throw new com.coupleai.coupleai.beinema.ai.AiUnavailableException();
            }
            throw failure;
        }


        String aiConversationId =
                metisConversation.getId();


        /*
         * =====================================================
         * 2. ساخت ChatRoom
         * =====================================================
         */

        ChatRoom chatRoom = ChatRoom.builder()

                .title(title)

                .creatorNote(cleanNote(request.getNote()))

                .status(
                        ChatRoomStatus.ACTIVE
                )

                .aiConversationId(
                        aiConversationId
                )

                .aiBotId(
                        agent.getAiBotId()
                )

                .createdBy(
                        user.getId()
                )

                .build();


        chatRoomRepository.save(chatRoom);


        /*
         * =====================================================
         * 3. اضافه کردن User به ChatRoom
         * =====================================================
         */

        ChatRoomParticipant participant =

                ChatRoomParticipant.builder()

                        .chatRoom(chatRoom)

                        .user(user)

                        .role(
                                ParticipantRole.OWNER
                        )

                        .sessionConsented(false)

                        .consentOffered(false)

                        // the rules were accepted on the create page; the first entry is the consent
                        .rulesAcceptedAt(java.time.Instant.now())

                        .build();


        participantRepository.save(participant);


        /*
         * =====================================================
         * 4. اضافه کردن Agent به ChatRoom
         * =====================================================
         */

        ChatRoomAgent chatRoomAgent =

                ChatRoomAgent.builder()

                        .chatRoom(chatRoom)

                        .agent(agent)

                        .active(
                                agent.getStatus()
                                        == AgentStatus.ACTIVE
                        )

                        .addedAt(
                                LocalDateTime.now()
                        )

                        .addedBy(
                                user.getId()
                        )

                        .build();


        chatRoomAgentRepository.save(
                chatRoomAgent
        );

        participationPauseService.startConsentGate(chatRoom, user);


        /*
         * =====================================================
         * 5. Response
         * =====================================================
         */

        return withAccessState(
                ChatRoomResponse.builder()

                .id(
                        chatRoom.getId()
                )

                .title(
                        chatRoom.getTitle()
                )

                .status(
                        chatRoom.getStatus()
                )

                .agents(

                        List.of(

                                AgentSummary.builder().stickerSet(agent.getStickerSet())

                                        .id(
                                                agent.getId()
                                        )

                                        .name(
                                                agent.getName()
                                        )

                                        .type(
                                                agent.getType().toString()
                                        )

                                        .avatar(
                                                agent.getAvatar()
                                        )

                                        .build()

                        )

                )

                .participants(
                        List.of(
                                ParticipantSummary.builder()
                                        .userId(user.getId())
                                        .name(user.visibleName())
                                        .role(ParticipantRole.OWNER)
                                        .sessionConsented(false)
                                        .build()
                        )
                )

                .createdBy(user.getId()),
                chatRoom
        );
    }


    /*public ChatRoomResponse createChatRoom(


            String email,

            CreateChatRoomRequest request

    ) {

        User user = userRepository

                .findByEmail(email)

                .orElseThrow(() ->

                        new RuntimeException(

                                "User not found"

                        )

                );


        Agent agent = agentRepository

                .findById(request.getAgentId())

                .orElseThrow(() ->

                        new RuntimeException(

                                "Agent not found"

                        )

                );


        if (

                agent.getStatus() != AgentStatus.ACTIVE

        ) {

            throw new RuntimeException(

                    "Agent is not active"

            );

        }

        String title = request.getTitle();

        if(title == null || title.isBlank()){
            title = "گفتگوی جدید";
        }
        ChatRoom chatRoom = ChatRoom.builder()

                .title(

                        title

                )

                .status(

                        ChatRoomStatus.ACTIVE

                )
                .createdBy(
                        user.getId()
                )

                .build();


        chatRoomRepository.save(chatRoom);


        ChatRoomParticipant participant =

                ChatRoomParticipant.builder()

                        .chatRoom(chatRoom)

                        .user(user)

                        .role(

                                ParticipantRole.OWNER

                        )

                        .build();


        participantRepository.save(participant);


        ChatRoomAgent chatRoomAgent =

                ChatRoomAgent.builder()

                        .chatRoom(chatRoom)

                        .agent(agent)

                        .active(agent.getStatus() == AgentStatus.ACTIVE)

                        .addedAt(LocalDateTime.now())

                        .addedBy(user.getId())

                        .build();


        chatRoomAgentRepository.save(chatRoomAgent);


        return ChatRoomResponse.builder()

                .id(chatRoom.getId())

                .title(chatRoom.getTitle())

                .status(chatRoom.getStatus())
                .agentDeliveredSeq(chatRoom.getAgentDeliveredSeq())
                .agentReadSeq(chatRoom.getAgentReadSeq())

                .agents(

                        List.of(

                                AgentSummary.builder().stickerSet(agent.getStickerSet())

                                        .id(agent.getId())

                                        .name(agent.getName())

                                        .type(agent.getType().toString())

                                        .avatar(agent.getAvatar())

                                        .build()

                        )

                )

                .build();

    }*/

    public List<ChatRoomResponse> getChatRooms(String email) {

        User user = userRepository
                .findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<ChatRoomParticipant> participants =
                participantRepository.findAllWithRoomByUserId(user.getId());

        if (participants.isEmpty()) {
            return List.of();
        }

        List<Long> roomIds = participants.stream()
                .map(ChatRoomParticipant::getChatRoom)
                .filter(Objects::nonNull)
                .map(ChatRoom::getId)
                .toList();

        Map<Long, LocalDateTime> lastUserMessageAt =
                lastUserMessageAtByRoom(roomIds, user.getId());

        return participants.stream()
                .map(participant -> {
                    ChatRoom chatRoom = participant.getChatRoom();
                    if (chatRoom == null) {
                        return null;
                    }

                    LocalDateTime activity = lastUserMessageAt.get(chatRoom.getId());
                    if (activity == null) {
                        activity = later(
                                participant.getCreatedAt(),
                                chatRoom.getCreatedAt()
                        );
                    }

                    return toChatRoomResponseSafe(chatRoom, toEpochMillis(activity));
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(
                        ChatRoomResponse::getLastActivityAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                ))
                .toList();

    }

    private Map<Long, LocalDateTime> lastUserMessageAtByRoom(
            List<Long> roomIds,
            Long userId
    ) {
        Map<Long, LocalDateTime> lastUserMessageAt = new HashMap<>();

        if (roomIds.isEmpty()) {
            return lastUserMessageAt;
        }

        for (Object[] row : messageRepository.findLastUserMessageAtByRoomIds(
                roomIds,
                userId,
                MessageSenderType.USER
        )) {
            if (row == null || row[0] == null || row[1] == null) {
                continue;
            }

            lastUserMessageAt.put(
                    ((Number) row[0]).longValue(),
                    toLocalDateTime(row[1])
            );
        }

        return lastUserMessageAt;
    }

    private ChatRoomResponse toChatRoomResponseSafe(
            ChatRoom chatRoom,
            Long lastActivityAt
    ) {
        try {
            List<AgentSummary> agents =
                    chatRoomAgentRepository
                            .findAllByChatRoom(chatRoom)
                            .stream()
                            .map(chatRoomAgent -> {
                                Agent agent = chatRoomAgent.getAgent();
                                return AgentSummary.builder().stickerSet(agent.getStickerSet())
                                        .id(agent.getId())
                                        .name(agent.getName())
                                        .type(agent.getType().toString())
                                        .avatar(agent.getAvatar())
                                        .build();
                            })
                            .toList();

            return withAccessState(
                    ChatRoomResponse.builder()
                            .id(chatRoom.getId())
                            .title(chatRoom.getTitle())
                            .status(chatRoom.getStatus())
                            .agentDeliveredSeq(chatRoom.getAgentDeliveredSeq())
                            .agentReadSeq(chatRoom.getAgentReadSeq())
                            .agents(agents)
                            .participants(toParticipantSummaries(chatRoom))
                            .lastActivityAt(lastActivityAt)
                            .createdBy(chatRoom.getCreatedBy()),
                    chatRoom
            );
        } catch (Exception exception) {
            return null;
        }
    }

    private static LocalDateTime later(LocalDateTime first, LocalDateTime second) {
        if (first == null) {
            return second;
        }
        if (second == null || first.isAfter(second)) {
            return first;
        }
        return second;
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        return null;
    }

    private static Long toEpochMillis(LocalDateTime time) {
        if (time == null) {
            return 0L;
        }
        return time.atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
    }

    public void deleteChatRoom(
            Long chatRoomId,
            String email
    ) {

        User user = userRepository
                .findByEmail(email)
                .orElseThrow(() ->
                        new RuntimeException("User not found"));

        ChatRoom chatRoom =
                chatRoomRepository.findById(chatRoomId)
                        .orElseThrow(() ->
                                new RuntimeException("Chat room not found"));

        boolean canDelete =
                Objects.equals(chatRoom.getCreatedBy(), user.getId())
                        || participantRepository.existsByChatRoomAndUserAndRole(
                                chatRoom,
                                user,
                                ParticipantRole.OWNER
                        )
                        || participantRepository.existsByChatRoomAndUserAndRole(
                                chatRoom,
                                user,
                                ParticipantRole.PARTNER_A
                        );

        if (!canDelete) {

            throw new RuntimeException(
                    "فقط سازنده گفتگو می‌تواند آن را حذف کند"
            );
        }

        sessionSummaryRepository.deleteAllByChatRoomId(chatRoomId);
        sessionParticipantSummaryRepository.deleteAllByChatRoomId(chatRoomId);
        counselingStateRepository.deleteAllByChatRoomId(chatRoomId);
        counselingEventRepository.deleteAllByChatRoomId(chatRoomId);
        cognitiveFindingRepository.deleteAllByChatRoomId(chatRoomId);
        clientIntentRepository.deleteAllByChatRoomId(chatRoomId);
        clarifyingQuestionRepository.deleteAllByChatRoomId(chatRoomId);
        directorDecisionRecordRepository.deleteAllByChatRoomId(chatRoomId);
        coupleTestRepository.deleteAllByChatRoomId(chatRoomId);
        assessmentAssignments.deleteAllByChatRoomId(chatRoomId);
        financeCardRepository.deleteAllByChatRoomId(chatRoomId);
        if (marketReportService != null) {
            marketReportService.deleteRoom(chatRoomId);
        }
        if (budgetService != null) {
            budgetService.deleteRoom(chatRoomId);
        }
        sessionMemoryRepository.deleteAllByChatRoomId(chatRoomId);
        serviceFeedbackRepository.deleteAllByChatRoomId(chatRoomId);
        personMilestoneRepository.deleteAllByChatRoomId(chatRoomId);
        sessionEndCheckRepository.deleteAllByChatRoomId(chatRoomId);
        safetyEventRepository.deleteAllByChatRoomId(chatRoomId);
        aiSessionPauseRepository.deleteAllByChatRoomId(chatRoomId);
        invitationRepository.deleteAllByChatRoom(chatRoom);
        relationshipInsightRepository.deleteAllByChatRoom(chatRoom);
        if (mirrorReadRepository != null) {
            mirrorReadRepository.deleteAllByReportIdIn(mirrorReportRepository.findAllByChatRoomId(chatRoomId).stream()
                    .map(com.coupleai.coupleai.beinema.mirror.MirrorReport::getId).toList());
        }
        mirrorReportRepository.deleteAllByChatRoomId(chatRoomId);
        teachCardRepository.deleteAllByChatRoomId(chatRoomId);
        agentAccessRepository.deleteByChatRoomId(chatRoomId);
        governanceLogRepository.deleteByChatRoomId(chatRoomId);
        chatFileService.deleteRoomFiles(chatRoomId);
        roomLockService.deleteRoom(chatRoomId);
        participantRepository.deleteAllByChatRoom(chatRoom);
        chatRoomAgentRepository.deleteAllByChatRoom(chatRoom);
        messageRepository.deleteAllByChatRoom(chatRoom);

        String metisConversation = chatRoom.getAiConversationId();
        entityManager.flush();
        entityManager.clear();
        chatRoomRepository.deleteById(chatRoomId);
        // session_records stay: no words in them, only what was billed
        metisService.forget(metisConversation);
        com.coupleai.coupleai.beinema.Entity.DeletionLog entry = new com.coupleai.coupleai.beinema.Entity.DeletionLog();
        entry.setScope(com.coupleai.coupleai.beinema.Entity.DeletionLog.ROOM);
        entry.setChatRoomId(chatRoomId);
        entry.setActorId(user.getId());
        entry.setMetisStatus(metisConversation == null || metisConversation.isBlank() ? "NONE" : "REQUESTED");
        deletionLogRepository.save(entry);
        chatRoomEventHub.publishNamed(chatRoomId, "room_deleted", java.util.Map.of("chatRoomId", chatRoomId));
    }


    public void leaveChatRoom(
            Long chatRoomId,
            String email
    ) {

        User user = userRepository
                .findByEmail(email)
                .orElseThrow(() ->
                        new RuntimeException("User not found"));

        ChatRoom chatRoom =
                chatRoomRepository.findById(chatRoomId)
                        .orElseThrow(() ->
                                new RuntimeException("Chat room not found"));

        ChatRoomParticipant participant =
                participantRepository.findByChatRoomAndUser(chatRoom, user)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "شما عضو این گفتگو نیستید."
                                ));

        boolean isOwner =
                chatRoom.getCreatedBy().equals(user.getId())
                        || participant.getRole() == ParticipantRole.OWNER
                        || participant.getRole() == ParticipantRole.PARTNER_A;

        if (isOwner) {
            throw new IllegalArgumentException(
                    "مالک نمی‌تواند از گفتگو خارج شود. در صورت نیاز گفتگو را حذف کنید."
            );
        }

        // someone who already left, or a closed room, was told once; no second notice
        if (participant.isActiveMember() && chatRoom.getStatus() != ChatRoomStatus.ENDED) {
            announceLeave(chatRoom, user);
        }
        participantRepository.deleteByChatRoomAndUser(chatRoom, user);
    }

    /** The creator can remove the other human member without deleting conversation history. */
    public void removePartner(Long chatRoomId, Long partnerId, String email) {
        User owner = userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalArgumentException("کاربر پیدا نشد."));
        ChatRoom room = chatRoomRepository.findById(chatRoomId)
                .orElseThrow(() -> new IllegalArgumentException("گفتگو پیدا نشد."));
        if (!Objects.equals(room.getCreatedBy(), owner.getId())) {
            throw new IllegalArgumentException("فقط سازندهٔ گفتگو می‌تواند عضو را حذف کند.");
        }
        if (room.getStatus() != ChatRoomStatus.ACTIVE || Objects.equals(partnerId, owner.getId())) {
            throw new IllegalArgumentException("حذف این عضو ممکن نیست.");
        }
        ChatRoomParticipant partner = participantRepository.findAllByChatRoom(room).stream()
                .filter(person -> Objects.equals(person.getUser().getId(), partnerId))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("عضو پیدا نشد."));
        participantRepository.delete(partner);
        participantRepository.flush();
        chatRoomEventHub.publishNamedToUser(chatRoomId, partnerId,
                "room_access_revoked", Map.of("chatRoomId", chatRoomId));
        chatRoomEventHub.revoke(chatRoomId, partnerId);
        announceLeave(room, partner.getUser());
    }

    private void announceLeave(ChatRoom chatRoom, User user) {
        int nextSequence = messageRepository
                .findMaxSequenceNumberByChatRoom(chatRoom)
                .orElse(0)
                + 1;

        Message event = Message.builder()
                .chatRoom(chatRoom)
                .senderType(MessageSenderType.SYSTEM)
                .senderId(user.getId())
                .content(user.visibleName() + " از گفتگو خارج شد")
                .status(MessageStatus.SENT)
                .sequenceNumber(nextSequence)
                .build();

        messageRepository.saveAndFlush(event);
        chatRealtimeService.publish(chatRoom.getId(), event);
    }


    public ChatRoomResponse getChatRoom(Long chatRoomId, String email) {

        User user = userRepository
                .findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));

        ChatRoom chatRoom = chatRoomRepository.findById(chatRoomId)
                .orElseThrow(() -> new RuntimeException("Chat room not found"));

        if (!participantRepository.existsByChatRoomAndUser(chatRoom, user)) {
            throw new RuntimeException("Access denied");
        }

        List<AgentSummary> agents =
                chatRoomAgentRepository
                        .findAllByChatRoom(chatRoom)
                        .stream()
                        .map(chatRoomAgent -> {
                            Agent agent = chatRoomAgent.getAgent();
                            return AgentSummary.builder().stickerSet(agent.getStickerSet())
                                    .id(agent.getId())
                                    .name(agent.getName())
                                    .type(agent.getType().toString())
                                    .avatar(agent.getAvatar())
                                    .build();
                        })
                        .toList();

        return withAccessState(
                ChatRoomResponse.builder()
                        .id(chatRoom.getId())
                        .title(chatRoom.getTitle())
                        .status(chatRoom.getStatus())
                        .agentDeliveredSeq(chatRoom.getAgentDeliveredSeq())
                        .agentReadSeq(chatRoom.getAgentReadSeq())
                        .agents(agents)
                        .participants(toParticipantSummaries(chatRoom))
                        .createdBy(chatRoom.getCreatedBy()),
                chatRoom
        );
    }


    private ChatRoomResponse withAccessState(
            ChatRoomResponse.ChatRoomResponseBuilder builder,
            ChatRoom chatRoom
    ) {
        participationPauseService.expireStale(chatRoom);

        // sessions are paid one by one (SessionBillingService); the counselor is always there
        return builder
                .hasActiveAgentAccess(true)
                .agentAccessExpiresAt(null)
                .sessionEnded(chatRoom.getStatus() != ChatRoomStatus.ACTIVE)
                .endedBy(chatRoom.getEndedBy())
                .session(sessionLifecycleService.describe(sessionLifecycleService.refresh(chatRoom)))
                .counselorStateAvailable(canSeeCounselorState())
                .insightUnread(insightUnread(chatRoom))
                .locked(lockedForMe(chatRoom))
                .build();
    }


    private boolean lockedForMe(ChatRoom chatRoom) {
        try {
            return roomLockService.isLocked(currentUserService.getCurrentUser().getId(), chatRoom.getId());
        } catch (RuntimeException noUser) {
            return false;
        }
    }


    private boolean insightUnread(ChatRoom chatRoom) {
        try {
            return relationshipInsightService.unreadFor(chatRoom, currentUserService.getCurrentUser());
        } catch (RuntimeException noUser) {
            return false;
        }
    }


    private boolean canSeeCounselorState() {
        try {
            return counselorStateService.canView(currentUserService.getCurrentUser());
        } catch (RuntimeException noUser) {
            return false;
        }
    }


    private List<ParticipantSummary> toParticipantSummaries(ChatRoom chatRoom) {

        return participantRepository.findAllByChatRoom(chatRoom)
                .stream()
                .map(item -> {
                    java.time.Instant until = participationPauseService.pausedUntil(item);
                    return ParticipantSummary.builder()
                            .userId(item.getUser().getId())
                            .name(item.getUser().visibleName())
                            .role(item.getRole())
                            .paused(until != null)
                            .pausedUntil(until == null ? null : until.toEpochMilli())
                            .reentryPending(Boolean.TRUE.equals(item.getReentryPending()))
                            .left(!item.isActiveMember())
                            .leftAt(item.getLeftAt() == null ? null : item.getLeftAt().toEpochMilli())
                            .rulesAccepted(item.getRulesAcceptedAt() != null)
                            .sessionConsented(item.getSessionConsented())
                            .deliveredSeq(item.getDeliveredSeq())
                            .readSeq(item.getReadSeq())
                            .build();
                })
                .toList();
    }

    private static String cleanNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String clean = note.trim();
        return clean.length() > 500 ? clean.substring(0, 500) : clean;
    }
}
