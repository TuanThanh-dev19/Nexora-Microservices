package com.nexora.ticket.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.catalog.CatalogClient;
import com.nexora.category.entity.FieldDefinition;
import com.nexora.category.entity.FieldOption;
import com.nexora.category.repository.FieldDefinitionRepository;
import com.nexora.category.repository.FieldOptionRepository;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.response.TicketActionResultResponse;
import com.nexora.ticket.dto.response.TicketDetailResponse;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.AttachmentType;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.entity.TicketAttachment;
import com.nexora.ticket.entity.TicketStatusHistory;
import com.nexora.ticket.repository.TicketAssignmentRepository;
import com.nexora.ticket.repository.TicketAttachmentRepository;
import com.nexora.ticket.repository.TicketFieldValueRepository;
import com.nexora.ticket.repository.TicketRepository;
import com.nexora.ticket.repository.TicketSpecifications;
import com.nexora.ticket.repository.TicketStatusHistoryRepository;
import com.nexora.user.entity.RoleCode;

@Service
@Transactional(readOnly = true)
public class TicketDetailService {
    private final TicketRepository tickets;
    private final FieldDefinitionRepository fields;
    private final FieldOptionRepository options;
    private final TicketFieldValueRepository values;
    private final TicketStatusHistoryRepository histories;
    private final TicketAttachmentRepository attachments;
    private final TicketAssignmentRepository assignments;
    private final IdentityClient identity;
    private final CatalogClient catalog;

    public TicketDetailService(TicketRepository tickets, FieldDefinitionRepository fields,
            FieldOptionRepository options, TicketFieldValueRepository values,
            TicketStatusHistoryRepository histories, TicketAttachmentRepository attachments,
            TicketAssignmentRepository assignments, IdentityClient identity, CatalogClient catalog) {
        this.tickets = tickets;
        this.fields = fields;
        this.options = options;
        this.values = values;
        this.histories = histories;
        this.attachments = attachments;
        this.assignments = assignments;
        this.identity = identity;
        this.catalog = catalog;
    }

    public TicketDetailResponse detail(Jwt jwt, Long ticketId) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        UserIdentity viewer;
        try {
            viewer = identity.get(Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        if (viewer == null || !"ACTIVE".equals(viewer.status()))
            throw new BadCredentialsException("Authentication required.");
        Set<RoleCode> roles = Arrays.stream(RoleCode.values())
                .filter(role -> viewer.roles().contains(role.name())).collect(Collectors.toSet());
        if (roles.isEmpty()) throw new AccessDeniedException("No ticket read role.");
        Ticket ticket = tickets.findOne(TicketSpecifications.visibleTo(viewer.id(), roles)
                .and(TicketSpecifications.id(ticketId))).orElseThrow(() ->
                        new ResourceNotFoundException("The requested ticket is unavailable."));

        Long formId = ticket.getFormVersion().getId();
        List<FieldDefinition> storedFields = fields.findByFormVersionIdOrderByDisplayOrderAscIdAsc(formId);
        List<FieldOption> storedOptions = options.findByFieldDefinitionFormVersionIdOrderByDisplayOrderAscIdAsc(formId);
        var dynamicValues = values.findByTicketIdOrderByFieldOrder(ticketId);
        List<TicketStatusHistory> statusHistory = histories.findByTicketIdOrderByChangedAtAscIdAsc(ticketId);
        List<TicketAttachment> attachmentMetadata = attachments
                .findByTicketIdAndAttachmentTypeInOrderByCreatedAtAscIdAsc(ticketId,
                        List.of(AttachmentType.REPORT_EVIDENCE, AttachmentType.WORK_RESULT));
        List<TicketAssignment> assignmentHistory = assignments.findByTicketIdOrderByAssignedAtDescIdDesc(ticketId);

        List<Long> userIds = new ArrayList<>();
        userIds.add(ticket.getReporterId());
        statusHistory.forEach(row -> userIds.add(row.getChangedBy()));
        attachmentMetadata.forEach(row -> userIds.add(row.getUploadedBy()));
        assignmentHistory.forEach(row -> {
            userIds.add(row.getTechnicianId());
            userIds.add(row.getAssignedBy());
        });
        Map<Long, UserIdentity> users = identity.resolveBatch(userIds.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));
        var catalogRows = catalog.resolveBatch(List.of(ticket.getLocationId()),
                ticket.getAssetId() == null ? List.of() : List.of(ticket.getAssetId()));
        var location = catalogRows.locations().stream().filter(row -> row.id().equals(ticket.getLocationId()))
                .findFirst().orElseThrow(CatalogClient.CatalogUnavailableException::new);
        var asset = ticket.getAssetId() == null ? null : catalogRows.assets().stream()
                .filter(row -> row.id().equals(ticket.getAssetId()))
                .findFirst().orElseThrow(CatalogClient.CatalogUnavailableException::new);

        TicketSummaryResponse summary = new TicketSummaryResponse(ticket.getId(), ticket.getTicketNumber(),
                ticket.getTitle(), ticket.getStatus(), ticket.getPriority(),
                new TicketSummaryResponse.CatalogReference(ticket.getCategory().getId(),
                        ticket.getCategory().getCode(), ticket.getCategory().getName()),
                new TicketSummaryResponse.CatalogReference(location.id(), location.code(), location.name()),
                asset == null ? null : new TicketSummaryResponse.AssetReference(asset.id(), asset.assetCode()),
                user(users, ticket.getReporterId()), ticket.getSlaDueAt(), ticket.getCreatedAt(), ticket.getUpdatedAt());

        Map<Long, List<FieldOption>> optionsByField = storedOptions.stream()
                .collect(Collectors.groupingBy(option -> option.getFieldDefinition().getId()));
        List<TicketDetailResponse.Field> formFields = storedFields.stream().map(field ->
                new TicketDetailResponse.Field(field.getId(), field.getFieldKey(), field.getLabel(),
                        field.getFieldType(), field.isRequired(), field.getDisplayOrder(),
                        optionsByField.getOrDefault(field.getId(), List.of()).stream()
                                .map(option -> new TicketDetailResponse.Option(option.getOptionValue(),
                                        option.getOptionLabel())).toList())).toList();
        var form = new TicketDetailResponse.StoredForm(formId, ticket.getFormVersion().getVersionNumber(),
                ticket.getFormVersion().getFormStatus(), formFields);
        var answerRows = dynamicValues.stream().map(row -> new TicketDetailResponse.DynamicValue(
                row.getFieldDefinition().getId(), row.getValueJson())).toList();
        var historyRows = statusHistory.stream().map(row -> new TicketDetailResponse.HistoryEntry(
                row.getId(), row.getFromStatus(), row.getToStatus(), row.getTransitionAction(),
                row.getReason(), user(users, row.getChangedBy()), row.getChangedAt())).toList();
        var attachmentRows = attachmentMetadata.stream().map(row -> new TicketDetailResponse.AttachmentMetadata(
                row.getId(), row.getFieldDefinition() == null ? null : row.getFieldDefinition().getId(),
                row.getAttachmentType(), row.getOriginalName(), row.getContentType(), row.getSizeBytes(),
                user(users, row.getUploadedBy()), row.getCreatedAt())).toList();
        var assignmentRows = assignmentHistory.stream().map(row ->
                new TicketActionResultResponse.CurrentAssignmentResponse(row.getId(), row.getTicketId(),
                        new TicketActionResultResponse.TechnicianSummary(row.getTechnicianId(),
                                fullName(users, row.getTechnicianId())),
                        new TicketActionResultResponse.UserSummary(row.getAssignedBy(),
                                fullName(users, row.getAssignedBy())),
                        row.getAssignedAt(), row.getAcceptedAt(), row.getEndedAt(),
                        row.getEndReason(), row.getOverrideReason())).toList();
        var currentAssignment = assignmentRows.stream().filter(row -> row.endedAt() == null)
                .findFirst().orElse(null);
        return new TicketDetailResponse(summary.id(), summary.ticketNumber(), summary.title(),
                summary.status(), summary.priority(), summary.category(), summary.location(), summary.asset(),
                summary.reporter(), summary.slaDueAt(), summary.createdAt(), summary.updatedAt(),
                ticket.getDescription(), ticket.getVersion(), form, answerRows, historyRows, attachmentRows,
                currentAssignment, assignmentRows, ticket.getResolutionOutcome(), ticket.getResolutionSummary(),
                ticket.getResolvedAt(), ticket.getClosedAt());
    }

    private TicketSummaryResponse.UserReference user(Map<Long, UserIdentity> users, Long id) {
        return new TicketSummaryResponse.UserReference(id, fullName(users, id));
    }

    private String fullName(Map<Long, UserIdentity> users, Long id) {
        UserIdentity user = users.get(id);
        if (user == null) throw new IdentityClient.IdentityUnavailableException(null);
        return user.fullName();
    }
}
