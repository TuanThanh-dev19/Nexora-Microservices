package com.nexora;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import com.mongodb.client.model.Filters;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.testsupport.TicketActionApiContract;

@SpringBootTest(properties = {"spring.data.mongodb.auto-index-creation=true", "spring.jpa.open-in-view=false"})
@Import(TestcontainersConfiguration.class)
@Testcontainers
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class TicketActionSqlServerIntegrationTest extends TicketActionApiContract {
    // Assignment publishes after SQL commit. The listener must never use the local monolith inbox.
    @Container
    static final MongoDBContainer MONGODB = new MongoDBContainer(DockerImageName.parse("mongo:8.0"));

    @DynamicPropertySource
    static void notificationStorage(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> MONGODB.getReplicaSetUrl("nexora_ticket_actions_test"));
    }

    @Test
    void assignmentWritesOnlyToTheTestInbox(@Autowired MongoTemplate mongo) {
        assertThat(mongo.getDb().getName()).isEqualTo("nexora_ticket_actions_test");
        review(f.own);
        assign(f.own);
        assertThat(mongo.getCollection("notifications").countDocuments(Filters.and(
                Filters.eq("ticketId", f.own.getId()),
                Filters.eq("recipientId", f.technician.getId()),
                Filters.eq("type", "TICKET_ASSIGNED")))).isEqualTo(1);
    }

    @Test
    void filteredIndexRejectsASecondActiveAssignmentEvenWithoutTheService() {
        review(f.own);
        assign(f.own);
        assertThatThrownBy(() -> tx(() -> {
            assignments.saveAndFlush(new TicketAssignment(
                    f.own.getId(), f.multi.getId(), f.manager.getId(), OffsetDateTime.now()));
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(assignments.findByTicketIdOrderByAssignedAtDescIdDesc(f.own.getId()))
                .hasSize(1);
    }
}
