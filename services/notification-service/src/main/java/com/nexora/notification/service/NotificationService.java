package com.nexora.notification.service;

import java.time.Instant;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.nexora.common.exception.InvalidPaginationException;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.common.pagination.PageResponse;
import com.nexora.common.pagination.PaginationDefaults;
import com.nexora.notification.document.NotificationDocument;
import com.nexora.notification.repository.NotificationRepository;

@Service
public class NotificationService {
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id"));
    private final NotificationRepository repository;
    private final MongoTemplate mongo;

    public NotificationService(NotificationRepository repository, MongoTemplate mongo) {
        this.repository = repository;
        this.mongo = mongo;
    }

    public PageResponse<NotificationDocument> getNotifications(long recipientId, int page, int size, boolean unreadOnly) {
        if (page < 0) throw new InvalidPaginationException("Page must be zero or greater.");
        if (size < 1 || size > PaginationDefaults.MAX_PAGE_SIZE) {
            throw new InvalidPaginationException("Size must be between 1 and " + PaginationDefaults.MAX_PAGE_SIZE + ".");
        }
        var request = PageRequest.of(page, size, NEWEST_FIRST);
        return PageResponse.from(unreadOnly
                ? repository.findByRecipientIdAndReadAtIsNull(recipientId, request)
                : repository.findByRecipientId(recipientId, request));
    }

    public long getUnreadCount(long recipientId) {
        return repository.countByRecipientIdAndReadAtIsNull(recipientId);
    }

    public NotificationDocument markRead(String id, long recipientId) {
        // Compare and set both fields in one document. A retry must keep the first readAt.
        var unread = Query.query(Criteria.where("_id").is(id).and("recipientId").is(recipientId)
                .and("readAt").is(null));
        var update = new Update().set("readAt", Instant.now()).set("read", true);
        var updated = mongo.findAndModify(unread, update, FindAndModifyOptions.options().returnNew(true),
                NotificationDocument.class);
        if (updated != null) return updated;
        return repository.findByIdAndRecipientId(id, recipientId).orElseThrow(() ->
                new ResourceNotFoundException("Notification " + id + " does not exist"));
    }
}
