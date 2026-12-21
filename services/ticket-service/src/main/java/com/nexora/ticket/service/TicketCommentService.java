package com.nexora.ticket.service;

import java.time.Clock;
import java.util.Locale;

import org.springframework.stereotype.Service;

import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.identity.IdentityClient;
import com.nexora.ticket.document.TicketCommentDocument;
import com.nexora.ticket.repository.TicketCommentRepository;
import com.nexora.ticket.repository.TicketRepository;

@Service
public class TicketCommentService {

    private final TicketCommentRepository repository;
    private final TicketRepository tickets;
    private final IdentityClient identity;
    private final Clock clock;

    public TicketCommentService(TicketCommentRepository repository, TicketRepository tickets,
            IdentityClient identity, Clock clock) {
        this.repository = repository;
        this.tickets = tickets;
        this.identity = identity;
        this.clock = clock;
    }

    public TicketCommentDocument create(Long ticketId, Long authorId, String body, String visibility) {
        if (ticketId == null) throw new ResourceNotFoundException("Ticket id is required");
        if (!tickets.existsById(ticketId)) {
            throw new ResourceNotFoundException("Ticket " + ticketId + " does not exist");
        }
        if (authorId == null) throw new ResourceNotFoundException("User id is required");
        var author = identity.get(authorId);
        if (author == null) throw new ResourceNotFoundException("User " + authorId + " does not exist");
        if (!authorId.equals(author.id())) throw new IdentityClient.IdentityUnavailableException(null);

        if (body == null || body.isBlank() || body.length() > 2000) {
            throw new BusinessRuleException("Comment body must contain between 1 and 2000 characters");
        }
        String normalizedVisibility = visibility == null
                ? "PUBLIC"
                : visibility.toUpperCase(Locale.ROOT);
        if (!normalizedVisibility.equals("PUBLIC") && !normalizedVisibility.equals("INTERNAL")) {
            throw new BusinessRuleException("Comment visibility must be PUBLIC or INTERNAL");
        }

        return repository.save(new TicketCommentDocument(
                null, null, ticketId, authorId, body, normalizedVisibility, clock.instant(), null));
    }
}
