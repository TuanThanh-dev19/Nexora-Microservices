package com.nexora.notification.document;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import com.nexora.notification.domain.NotificationType;

@Document("notifications")
@CompoundIndex(name = "idx_notification_recipient_read_time",
        def = "{'recipientId': 1, 'read': 1, 'createdAt': -1}")
@CompoundIndex(name = "idx_notification_recipient_time",
        def = "{'recipientId': 1, 'createdAt': -1, '_id': -1}")
@CompoundIndex(name = "idx_notification_recipient_read_at",
        def = "{'recipientId': 1, 'readAt': 1, 'createdAt': -1, '_id': -1}")
public class NotificationDocument {

    @Id
    private String id;

    @Indexed(name = "uq_notification_legacy_sql_id", unique = true, sparse = true)
    private Long legacySqlId;

    @Indexed(name = "uq_notification_event_key", unique = true, sparse = true)
    private String eventKey;

    private Long recipientId;
    private Long ticketId;
    private NotificationType type;
    private String notificationType;
    private String title;
    private String message;
    private boolean read;
    private Instant readAt;
    private Instant createdAt;

    public static NotificationDocument fromEvent(String eventId, String eventKey, long recipientId,
            long ticketId, NotificationType type, String title, String message, Instant createdAt) {
        var document = new NotificationDocument();
        document.id = eventId;
        document.eventKey = eventKey;
        document.recipientId = recipientId;
        document.ticketId = ticketId;
        document.type = type;
        document.notificationType = type.name();
        document.title = title;
        document.message = message;
        document.createdAt = createdAt;
        return document;
    }

    public String getId() { return id; }
    public Long getLegacySqlId() { return legacySqlId; }
    public String getEventKey() { return eventKey; }
    public Long getRecipientId() { return recipientId; }
    public Long getTicketId() { return ticketId; }
    public NotificationType getType() { return type; }
    public String getNotificationType() { return notificationType != null ? notificationType : (type != null ? type.name() : null); }
    public String getTitle() { return title; }
    public String getMessage() { return message; }
    public boolean isRead() { return readAt != null || read; }
    public Instant getReadAt() { return readAt; }
    public Instant getCreatedAt() { return createdAt; }
}
