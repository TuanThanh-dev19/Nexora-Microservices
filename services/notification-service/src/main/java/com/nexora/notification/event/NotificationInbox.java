package com.nexora.notification.event;

import java.util.Objects;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.util.Assert;

import com.nexora.notification.document.NotificationDocument;

import static com.nexora.notification.event.InvalidTicketEvent.require;

final class NotificationInbox {
    private final MongoTemplate mongo;

    NotificationInbox(MongoTemplate mongo) {
        var collection = mongo.getCollection(mongo.getCollectionName(NotificationDocument.class));
        Assert.state(collection.getWriteConcern().isAcknowledged(), "Acknowledged MongoDB writes are required");
        var keys = new Document("eventKey", 1);
        var indexes = collection.listIndexes().into(new java.util.ArrayList<>());
        Assert.state(indexes.stream().anyMatch(index -> keys.equals(index.get("key"))
                && Boolean.TRUE.equals(index.get("unique")) && !index.containsKey("partialFilterExpression")),
                "A unique eventKey index is required before consuming Ticket events");
        this.mongo = mongo;
    }

    void deliver(NotificationDocument item) {
        // Quarantine is immutable during consumption. Never promote a reused historical key.
        var key = Criteria.where("eventKey").is(item.getEventKey());
        require(!mongo.exists(Query.query(key), "notifications_quarantine"), "QUARANTINED_KEY");
        try {
            // One atomic insert. Both the event UUID (_id) and business eventKey are unique.
            // A save/upsert here could reset readAt or change the recipient on a replay.
            mongo.insert(item);
        } catch (DuplicateKeyException duplicate) {
            var identities = new Criteria().orOperator(key, Criteria.where("_id").is(item.getId()));
            var matches = mongo.find(Query.query(identities), NotificationDocument.class);
            if (matches.isEmpty()) throw duplicate;
            require(matches.size() == 1 && sameNotification(matches.getFirst(), item), "EVENT_CONFLICT");
        }
    }

    private static boolean sameNotification(NotificationDocument stored, NotificationDocument incoming) {
        // Migrated records can have ObjectId and a different delivery timestamp.
        return Objects.equals(stored.getEventKey(), incoming.getEventKey())
                && Objects.equals(stored.getRecipientId(), incoming.getRecipientId())
                && Objects.equals(stored.getTicketId(), incoming.getTicketId())
                && stored.getType() == incoming.getType()
                && Objects.equals(stored.getTitle(), incoming.getTitle())
                && Objects.equals(stored.getMessage(), incoming.getMessage());
    }
}
