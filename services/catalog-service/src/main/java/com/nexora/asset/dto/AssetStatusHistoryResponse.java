package com.nexora.asset.dto;

import java.time.OffsetDateTime;

import com.nexora.asset.entity.AssetStatus;
import com.nexora.asset.entity.AssetStatusHistory;

import io.swagger.v3.oas.annotations.media.Schema;

public record AssetStatusHistoryResponse(
        Long id,
        Long assetId,
        AssetStatus fromStatus,
        AssetStatus toStatus,
        String reason,
        UserReference changedBy,
        Long ticketId,
        OffsetDateTime changedAt
) {
    @Schema(name = "AssetHistoryUserReference")
    public record UserReference(Long id, String fullName, String email) {}

    public static AssetStatusHistoryResponse from(AssetStatusHistory history, com.nexora.identity.IdentityClient.UserIdentity actor) {
        UserReference userRef = actor != null
                ? new UserReference(
                        actor.id(), actor.fullName(), actor.email())
                : null;

        return new AssetStatusHistoryResponse(
                history.getId(),
                history.getAsset() != null ? history.getAsset().getId() : null,
                history.getFromStatus(),
                history.getToStatus(),
                history.getReason(),
                userRef,
                history.getTicketId(),
                history.getChangedAt()
        );
    }
}
