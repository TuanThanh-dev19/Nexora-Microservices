package com.nexora.ticket.service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.common.exception.StaleWriteException;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.request.CloseTicketRequest;
import com.nexora.ticket.dto.request.AssignTicketRequest;
import com.nexora.ticket.dto.request.StartTicketRequest;
import com.nexora.ticket.dto.request.AddWorkLogRequest;
import com.nexora.ticket.dto.request.ResolveTicketRequest;
import com.nexora.ticket.dto.request.ReassignTicketRequest;
import com.nexora.ticket.dto.response.WorkLogResponse;
import com.nexora.ticket.dto.response.WorkLogCreatedResponse;
import com.nexora.ticket.dto.request.ReviewTicketRequest;
import com.nexora.ticket.dto.response.TicketActionResultResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAction;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.entity.TicketStatus;
import com.nexora.ticket.entity.TicketStatusHistory;
import com.nexora.ticket.entity.WorkLog;
import com.nexora.ticket.repository.TicketAssignmentRepository;
import com.nexora.ticket.repository.TicketRepository;
import com.nexora.ticket.repository.TicketSpecifications;
import com.nexora.ticket.repository.TicketStatusHistoryRepository;
import com.nexora.ticket.repository.WorkLogRepository;
import com.nexora.user.entity.RoleCode;
import com.nexora.user.repository.TechnicianProfileRepository;
import com.nexora.common.exception.UnsupportedFilterException;
import org.springframework.util.MultiValueMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@Service
@Transactional
public class TicketWorkflowService {
    private final IdentityClient identity;
    private final TicketRepository tickets;
    private final TicketAssignmentRepository assignments;
    private final TicketStatusHistoryRepository histories;
    private final TechnicianEligibilityService eligibility;
    private final WorkLogRepository workLogs;
    private final TechnicianProfileRepository profiles;
    private final TicketOutboxWriter outbox;
    private final TicketAuditWriter audit;

    public TicketWorkflowService(IdentityClient identity, TicketRepository tickets,
            TicketAssignmentRepository assignments, TicketStatusHistoryRepository histories,
            TechnicianEligibilityService eligibility, WorkLogRepository workLogs,
            TechnicianProfileRepository profiles, TicketOutboxWriter outbox, TicketAuditWriter audit) {
        this.identity = identity;
        this.tickets = tickets;
        this.assignments = assignments;
        this.histories = histories;
        this.eligibility = eligibility;
        this.workLogs = workLogs;
        this.profiles = profiles;
        this.outbox = outbox;
        this.audit = audit;
    }

    public TicketActionResultResponse review(Jwt jwt, Long ticketId, ReviewTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        if (!viewer.roles().contains("MANAGER") && !viewer.roles().contains("ADMIN"))
            throw new AccessDeniedException("Only managers and admins can manage ticket assignments.");
        Ticket ticket = locked(ticketId, request.version());
        TicketStatus from = ticket.getStatus();
        ticket.changeStatus(TicketWorkflowContract.requireTransition(from, TicketAction.BEGIN_REVIEW)
                .targetStatus());
        histories.save(new TicketStatusHistory(ticket, from, ticket.getStatus(),
                TicketAction.BEGIN_REVIEW, null, viewer.id(), now()));
        tickets.flush();
        audit.transition(ticket, viewer.id(), TicketAction.BEGIN_REVIEW, from);
        return new TicketActionResultResponse(ticket.getId(), ticket.getStatus(), ticket.getVersion(), null);
    }

    public TicketActionResultResponse close(Jwt jwt, Long ticketId, CloseTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        Set<RoleCode> roles = Arrays.stream(RoleCode.values())
                .filter(role -> viewer.roles().contains(role.name())).collect(Collectors.toSet());
        Ticket ticket = tickets.findByIdForUpdate(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("The requested ticket is unavailable."));
        if (!tickets.exists(TicketSpecifications.visibleTo(viewer.id(), roles)
                .and(TicketSpecifications.id(ticketId))))
            throw new ResourceNotFoundException("The requested ticket is unavailable.");
        if (!roles.contains(RoleCode.REQUESTER) || !ticket.getReporterId().equals(viewer.id()))
            throw new AccessDeniedException("Only the reporter with REQUESTER role can close the ticket.");
        if (!Objects.equals(ticket.getVersion(), request.version())) throw new StaleWriteException();
        TicketWorkflowContract.requireTransition(ticket.getStatus(), TicketAction.CLOSE);
        if (assignments.existsByTicketIdAndEndedAtIsNull(ticketId))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "A resolved ticket cannot have an active assignment.");
        OffsetDateTime at = now();
        TicketStatus from = ticket.getStatus();
        ticket.close(at);
        String reason = request.reason() == null || request.reason().trim().isEmpty()
                ? null : request.reason().trim();
        histories.save(new TicketStatusHistory(ticket, from, TicketStatus.CLOSED,
                TicketAction.CLOSE, reason, viewer.id(), at));
        tickets.flush();
        audit.transition(ticket, viewer.id(), TicketAction.CLOSE, from);
        return new TicketActionResultResponse(ticket.getId(), ticket.getStatus(), ticket.getVersion(), null);
    }

    public TicketActionResultResponse assign(Jwt jwt, Long ticketId, AssignTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        if (!viewer.roles().contains("MANAGER") && !viewer.roles().contains("ADMIN"))
            throw new AccessDeniedException("Only managers and admins can manage ticket assignments.");
        Ticket ticket = locked(ticketId, request.version());
        TicketWorkflowContract.requireTransition(ticket.getStatus(), TicketAction.ASSIGN);
        if (assignments.existsByTicketIdAndEndedAtIsNull(ticketId))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Ticket already has an active assignment.");
        var evaluation = eligibility.evaluateForAssignment(ticket, request.technicianId());
        if (!evaluation.eligible())
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Technician is not eligible: " + String.join(", ", evaluation.reasons()));

        OffsetDateTime at = now();
        TicketAssignment assignment = assignments.save(new TicketAssignment(ticketId,
                request.technicianId(), viewer.id(), at));
        TicketStatus from = ticket.getStatus();
        ticket.changeStatus(TicketStatus.ASSIGNED);
        histories.save(new TicketStatusHistory(ticket, from, TicketStatus.ASSIGNED,
                TicketAction.ASSIGN, null, viewer.id(), at));
        outbox.assigned(ticket, assignment, viewer.id());
        tickets.flush();
        audit.assigned(ticket, viewer.id(), from, assignment);
        var current = new TicketActionResultResponse.CurrentAssignmentResponse(assignment.getId(), ticketId,
                new TicketActionResultResponse.TechnicianSummary(evaluation.user().id(),
                        evaluation.user().fullName()),
                new TicketActionResultResponse.UserSummary(viewer.id(), viewer.fullName()),
                assignment.getAssignedAt(), assignment.getAcceptedAt(), assignment.getEndedAt(),
                assignment.getEndReason(), assignment.getOverrideReason());
        return new TicketActionResultResponse(ticketId, ticket.getStatus(), ticket.getVersion(), current);
    }

    public TicketActionResultResponse start(Jwt jwt, Long ticketId, StartTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        Ticket ticket = lockedVisibleForTechnician(viewer, ticketId, request.version());
        TicketWorkflowContract.requireTransition(ticket.getStatus(), TicketAction.START_WORK);
        TicketAssignment assignment = assignments.findByTicketIdAndEndedAtIsNull(ticketId)
                .orElseThrow(() -> new com.nexora.common.exception.BusinessRuleException(
                        "Ticket has no active assignment."));
        if (!assignment.getTechnicianId().equals(viewer.id()))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Only the current assigned technician can start work.");
        OffsetDateTime at = now();
        TicketStatus from = ticket.getStatus();
        ticket.changeStatus(TicketStatus.IN_PROGRESS);
        assignment.accept(at);
        histories.save(new TicketStatusHistory(ticket, from, TicketStatus.IN_PROGRESS,
                TicketAction.START_WORK, null, viewer.id(), at));
        tickets.flush();
        UserIdentity assignedBy = identity.get(assignment.getAssignedBy());
        if (assignedBy == null) throw new IdentityClient.IdentityUnavailableException(null);
        audit.started(ticket, viewer.id(), from, assignment.getId());
        return new TicketActionResultResponse(ticketId, ticket.getStatus(), ticket.getVersion(),
                currentAssignment(assignment, viewer, assignedBy));
    }

    public TicketActionResultResponse reassign(Jwt jwt, Long ticketId, ReassignTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        if (!viewer.roles().contains("MANAGER") && !viewer.roles().contains("ADMIN"))
            throw new AccessDeniedException("Only managers and admins can manage ticket assignments.");
        Ticket ticket = locked(ticketId, request.version());
        TicketWorkflowContract.requireTransition(ticket.getStatus(), TicketAction.REASSIGN);
        TicketAssignment current = assignments.findByTicketIdAndEndedAtIsNull(ticketId)
                .orElseThrow(() -> new com.nexora.common.exception.BusinessRuleException(
                        "Ticket has no active assignment."));
        if (current.getTechnicianId().equals(request.technicianId()))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Choose a different technician for reassignment.");
        var evaluation = eligibility.evaluateForAssignment(ticket, request.technicianId());
        if (!evaluation.eligible())
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Technician is not eligible: " + String.join(", ", evaluation.reasons()));

        OffsetDateTime at = now();
        current.end(at, request.reason());
        assignments.flush();
        TicketAssignment replacement = assignments.save(new TicketAssignment(ticketId,
                request.technicianId(), viewer.id(), at));
        ticket.touch(at);
        histories.save(new TicketStatusHistory(ticket, TicketStatus.ASSIGNED, TicketStatus.ASSIGNED,
                TicketAction.REASSIGN, request.reason(), viewer.id(), at));
        tickets.flush();
        audit.reassigned(ticket, viewer.id(), current, replacement);
        return new TicketActionResultResponse(ticketId, ticket.getStatus(), ticket.getVersion(),
                currentAssignment(replacement, evaluation.user(), viewer));
    }

    @Transactional(readOnly = true)
    public List<WorkLogResponse> workLogs(Jwt jwt, Long ticketId,
            MultiValueMap<String, String> queryParameters) {
        if (queryParameters != null && !queryParameters.isEmpty())
            throw new UnsupportedFilterException("Query parameters are not supported for work logs.");
        UserIdentity viewer = viewer(jwt);
        Set<RoleCode> roles = roles(viewer);
        Ticket ticket = tickets.findOne(TicketSpecifications.visibleTo(viewer.id(), roles)
                .and(TicketSpecifications.id(ticketId))).orElseThrow(() ->
                        new ResourceNotFoundException("The requested ticket is unavailable."));
        List<WorkLog> rows = workLogs.findByTicketIdOrderByCreatedAtAscIdAsc(ticket.getId());
        Map<Long, UserIdentity> users = identity.resolveBatch(rows.stream().map(WorkLog::getTechnicianId)
                        .distinct().toList()).stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));
        return rows.stream().map(row -> mapWorkLog(row, users.get(row.getTechnicianId()))).toList();
    }

    public WorkLogCreatedResponse addWorkLog(Jwt jwt, Long ticketId, AddWorkLogRequest request) {
        UserIdentity viewer = viewer(jwt);
        Ticket ticket = lockedVisibleForTechnician(viewer, ticketId, request.version());
        if (ticket.getStatus() != TicketStatus.IN_PROGRESS)
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Ticket must be in IN_PROGRESS status to add work log.");
        TicketAssignment assignment = assignments.findByTicketIdAndEndedAtIsNull(ticketId)
                .orElseThrow(() -> new com.nexora.common.exception.BusinessRuleException(
                        "Ticket has no active assignment."));
        if (!assignment.getTechnicianId().equals(viewer.id()))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Only the current assigned technician can add work logs.");
        OffsetDateTime at = now();
        WorkLog log = workLogs.save(new WorkLog(ticket, viewer.id(), request.logType(), request.content(),
                request.startedAt(), request.endedAt(), request.minutesSpent(), at));
        ticket.touch(at);
        tickets.flush();
        audit.workLogged(ticket, viewer.id(), log);
        return new WorkLogCreatedResponse(log.getId(), ticketId,
                new WorkLogResponse.TechnicianSummary(viewer.id(), viewer.fullName()), log.getLogType(),
                log.getWorkDescription(), log.getStartedAt(), log.getEndedAt(), log.getMinutesSpent(),
                log.getCreatedAt(), ticket.getVersion());
    }

    public TicketActionResultResponse resolve(Jwt jwt, Long ticketId, ResolveTicketRequest request) {
        UserIdentity viewer = viewer(jwt);
        Ticket ticket = lockedVisibleForTechnician(viewer, ticketId, request.version());
        if (ticket.getStatus() != TicketStatus.IN_PROGRESS)
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Ticket must be in IN_PROGRESS status to resolve.");
        TicketWorkflowContract.requireTransition(ticket.getStatus(), TicketAction.RESOLVE);
        TicketAssignment assignment = assignments.findByTicketIdAndEndedAtIsNull(ticketId)
                .orElseThrow(() -> new com.nexora.common.exception.BusinessRuleException(
                        "Ticket has no active assignment."));
        if (!assignment.getTechnicianId().equals(viewer.id()))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Only the current assigned technician can resolve the ticket.");
        if (!workLogs.existsByTicketId(ticketId))
            throw new com.nexora.common.exception.BusinessRuleException(
                    "Ticket must have at least one saved work log before resolving.");
        profiles.findByIdForUpdate(viewer.id());
        OffsetDateTime at = now();
        ticket.resolve(request.resolutionOutcome(), request.resolutionSummary(), at);
        assignment.end(at, "RESOLVED");
        TicketStatusHistory history = histories.save(new TicketStatusHistory(ticket,
                TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED,
                TicketAction.RESOLVE, null, viewer.id(), at));
        outbox.resolved(ticket, history.getId(), viewer.id());
        tickets.flush();
        audit.resolved(ticket, viewer.id());
        return new TicketActionResultResponse(ticketId, ticket.getStatus(), ticket.getVersion(), null);
    }

    private Ticket lockedVisibleForTechnician(UserIdentity viewer, Long ticketId, Long version) {
        Set<RoleCode> actorRoles = roles(viewer);
        if (!actorRoles.contains(RoleCode.TECHNICIAN))
            throw new AccessDeniedException("Only technicians can manage assigned work.");
        Ticket ticket = tickets.findByIdForUpdate(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("The requested ticket is unavailable."));
        boolean visible = actorRoles.contains(RoleCode.ADMIN) || actorRoles.contains(RoleCode.MANAGER)
                || assignments.existsByTicketIdAndTechnicianId(ticketId, viewer.id())
                || (actorRoles.contains(RoleCode.REQUESTER) && ticket.getReporterId().equals(viewer.id()));
        if (!visible) throw new ResourceNotFoundException("The requested ticket is unavailable.");
        if (!Objects.equals(ticket.getVersion(), version)) throw new StaleWriteException();
        return ticket;
    }

    private Set<RoleCode> roles(UserIdentity viewer) {
        return Arrays.stream(RoleCode.values())
                .filter(role -> viewer.roles().contains(role.name())).collect(Collectors.toSet());
    }

    private TicketActionResultResponse.CurrentAssignmentResponse currentAssignment(
            TicketAssignment assignment, UserIdentity technician, UserIdentity assignedBy) {
        return new TicketActionResultResponse.CurrentAssignmentResponse(assignment.getId(),
                assignment.getTicketId(), new TicketActionResultResponse.TechnicianSummary(
                        technician.id(), technician.fullName()),
                new TicketActionResultResponse.UserSummary(assignedBy.id(), assignedBy.fullName()),
                assignment.getAssignedAt(), assignment.getAcceptedAt(), assignment.getEndedAt(),
                assignment.getEndReason(), assignment.getOverrideReason());
    }

    private WorkLogResponse mapWorkLog(WorkLog log, UserIdentity technician) {
        if (technician == null) throw new IdentityClient.IdentityUnavailableException(null);
        return new WorkLogResponse(log.getId(), log.getTicket().getId(),
                new WorkLogResponse.TechnicianSummary(technician.id(), technician.fullName()),
                log.getLogType(), log.getWorkDescription(), log.getStartedAt(), log.getEndedAt(),
                log.getMinutesSpent(), log.getCreatedAt());
    }

    private Ticket locked(Long id, Long version) {
        Ticket ticket = tickets.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("The requested ticket is unavailable."));
        if (!Objects.equals(ticket.getVersion(), version)) throw new StaleWriteException();
        return ticket;
    }

    private UserIdentity viewer(Jwt jwt) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        UserIdentity user;
        try {
            user = identity.get(Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        if (user == null || !"ACTIVE".equals(user.status()))
            throw new BadCredentialsException("Authentication required.");
        return user;
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }
}
