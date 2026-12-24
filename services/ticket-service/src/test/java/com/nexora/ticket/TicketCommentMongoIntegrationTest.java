package com.nexora.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Date;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.nexora.ticket.document.TicketCommentDocument;
import com.nexora.ticket.repository.TicketCommentRepository;

@DataMongoTest
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RUN_MONGODB_IT", matches = "(?i)true")
class TicketCommentMongoIntegrationTest {
    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:8.0"));
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    @DynamicPropertySource
    static void connection(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("nexora_ticket_test"));
    }

    @Autowired TicketCommentRepository comments;
    @Autowired MongoTemplate mongo;

    @BeforeEach
    void clearTestCollection() {
        assertThat(mongo.getDb().getName()).isEqualTo("nexora_ticket_test");
        comments.deleteAll();
    }

    private TicketCommentDocument comment(Long legacyId, long ticket, Instant created) {
        return new TicketCommentDocument(null, legacyId, ticket, 2L, "Text", "PUBLIC", created, null);
    }

    @Test
    void sparseIndexPermitsMultipleNewCommentsButRejectsDuplicateLegacyIds() {
        comments.save(comment(null, 1, NOW));
        comments.save(comment(null, 1, NOW.plusSeconds(1)));
        comments.save(comment(42L, 1, NOW));
        assertThatThrownBy(() -> comments.save(comment(42L, 2, NOW))).isInstanceOf(DuplicateKeyException.class);
        assertThat(comments.count()).isEqualTo(3);
        assertThat(mongo.indexOps(TicketCommentDocument.class).getIndexInfo())
                .extracting(index -> index.getName()).contains("uq_comment_legacy_sql_id", "idx_comment_ticket_time");
    }

    @Test
    void returnsOnlyOneTicketsCommentsChronologically() {
        var later = comments.save(comment(null, 1, NOW.plusSeconds(1)));
        comments.save(comment(null, 2, NOW));
        var earlier = comments.save(comment(null, 1, NOW));
        assertThat(comments.findByTicketIdOrderByCreatedAtAsc(1L))
                .extracting(TicketCommentDocument::getId).containsExactly(earlier.getId(), later.getId());
    }

    @Test
    void readsHistoricalTypeHintAndEditTimestampWithoutRewritingSourceFields() {
        var raw = new Document("_id", "from-sql")
                .append("_class", "com.nexora.ticket.comment.document.TicketCommentDocument")
                .append("ticketId", 1L).append("authorId", 2L).append("legacySqlId", 23L)
                .append("body", "Existing comment").append("visibility", "INTERNAL")
                .append("createdAt", Date.from(NOW)).append("editedAt", Date.from(NOW.plusSeconds(60)));
        mongo.getCollection("ticket_comments").insertOne(raw);
        var comment = comments.findByLegacySqlId(23L).orElseThrow();
        assertThat(comment.getId()).isEqualTo("from-sql");
        assertThat(comment.getVisibility()).isEqualTo("INTERNAL");
        assertThat(comment.getEditedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(mongo.getCollection("ticket_comments").find().first()).isEqualTo(raw);
    }
}
