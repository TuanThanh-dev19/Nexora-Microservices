package com.nexora.notification.event;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.util.Assert;

import com.mongodb.client.model.IndexOptions;

import static com.nexora.notification.event.InvalidTicketEvent.require;

final class TicketAuditConsumer {
    private static final String COLLECTION = "audit_events";
    private final TicketAuditDecoder decoder;
    private final MongoTemplate mongo;

    TicketAuditConsumer(TicketAuditDecoder decoder, MongoTemplate mongo) {
        this.decoder = decoder;
        this.mongo = mongo;
        var events = mongo.getCollection(COLLECTION);
        Assert.state(events.getWriteConcern().isAcknowledged(), "Audit writes must be acknowledged");
        // Same definitions as the legacy archive. Never drop indexes or rewrite historical documents.
        events.createIndex(new Document("targetType", 1).append("targetId", 1).append("createdAt", -1),
                new IndexOptions().name("idx_audit_target_time"));
        events.createIndex(new Document("actorId", 1).append("createdAt", -1),
                new IndexOptions().name("idx_audit_actor_time").sparse(true));
        events.createIndex(new Document("legacySqlId", 1),
                new IndexOptions().name("uq_audit_legacy_sql_id").unique(true).sparse(true));
    }

    @KafkaListener(id = "ticketAudit", topics = "${app.audit.topic}", groupId = "${app.audit.group}")
    public void consume(ConsumerRecord<byte[], byte[]> record) {
        var audit = decoder.decode(record.key(), record.value());
        try {
            mongo.execute(COLLECTION, collection -> collection.insertOne(audit));
        } catch (DuplicateKeyException duplicate) {
            var existing = mongo.getCollection(COLLECTION).find(new Document("_id", audit.get("_id"))).first();
            if (existing == null) throw duplicate;
            require(existing.equals(audit), "AUDIT_CONFLICT");
        }
    }
}
