package com.nexora.ticket.dto.response;

import java.time.OffsetDateTime;

import com.nexora.ticket.entity.TicketStatus;

import io.swagger.v3.oas.annotations.media.Schema;

public record TicketActionResultResponse(
        Long id,
        TicketStatus status,
        Long version,
        CurrentAssignmentResponse currentAssignment) {

    public record CurrentAssignmentResponse(
            Long id,
            Long ticketId,
            TechnicianSummary technician,
            UserSummary assignedBy,
            OffsetDateTime assignedAt,
            OffsetDateTime acceptedAt,
            OffsetDateTime endedAt,
            String endReason,
            String overrideReason) {
    }

    @Schema(name = "AssignmentTechnicianSummary")
    public record TechnicianSummary(Long technicianId, String fullName) {}

    @Schema(name = "AssignmentUserSummary")
    public record UserSummary(Long id, String fullName) {
    }
}
