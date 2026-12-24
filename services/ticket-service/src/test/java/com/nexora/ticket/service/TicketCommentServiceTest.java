package com.nexora.ticket.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.IdentityUnavailableException;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.repository.TicketCommentRepository;
import com.nexora.ticket.repository.TicketRepository;

class TicketCommentServiceTest {
    private final TicketRepository tickets = mock(TicketRepository.class);
    private final IdentityClient identity = mock(IdentityClient.class);
    private final TicketCommentRepository comments = mock(TicketCommentRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
    private final TicketCommentService service = new TicketCommentService(comments, tickets, identity, clock);

    private UserIdentity author(long id) {
        return new UserIdentity(id, null, "Author", "ACTIVE", List.of("REQUESTER"), 1L);
    }

    @Test
    void preservesBodyAndDefaultsToPublic() {
        when(tickets.existsById(1L)).thenReturn(true);
        when(identity.get(2L)).thenReturn(author(2));
        when(comments.save(any())).thenAnswer(call -> call.getArgument(0));
        var comment = service.create(1L, 2L, " text ", null);
        assertThat(comment.getTicketId()).isEqualTo(1L);
        assertThat(comment.getAuthorId()).isEqualTo(2L);
        assertThat(comment.getBody()).isEqualTo(" text ");
        assertThat(comment.getVisibility()).isEqualTo("PUBLIC");
        assertThat(comment.getLegacySqlId()).isNull();
        assertThat(comment.getCreatedAt()).isEqualTo(clock.instant());
        assertThat(comment.getEditedAt()).isNull();
        assertThat(service.create(1L, 2L, "a".repeat(2000), "internal").getVisibility()).isEqualTo("INTERNAL");
    }

    @Test
    void rejectsBlankOrOversizedBodyAndUnsupportedVisibility() {
        when(tickets.existsById(1L)).thenReturn(true);
        when(identity.get(2L)).thenReturn(author(2));
        for (String body : new String[] {null, "", "   ", "a".repeat(2001)}) {
            assertThatThrownBy(() -> service.create(1L, 2L, body, null)).isInstanceOf(BusinessRuleException.class);
        }
        assertThatThrownBy(() -> service.create(1L, 2L, "x", "PRIVATE")).isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(comments);
    }

    @Test
    void rejectsMissingTicketBeforeCallingIdentity() {
        assertThatThrownBy(() -> service.create(null, 2L, "x", null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.create(1L, 2L, "x", null)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(identity, comments);
    }

    @Test
    void missingAuthorMismatchedResponseAndOutageNeverWriteDocuments() {
        when(tickets.existsById(1L)).thenReturn(true);
        when(identity.get(2L)).thenReturn(null, author(3)).thenThrow(new IdentityUnavailableException(null));
        assertThatThrownBy(() -> service.create(1L, null, "x", null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.create(1L, 2L, "x", null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.create(1L, 2L, "x", null)).isInstanceOf(IdentityUnavailableException.class);
        assertThatThrownBy(() -> service.create(1L, 2L, "x", null)).isInstanceOf(IdentityUnavailableException.class);
        verifyNoInteractions(comments);
    }
}
