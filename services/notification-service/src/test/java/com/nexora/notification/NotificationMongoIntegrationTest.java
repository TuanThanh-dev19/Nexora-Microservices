package com.nexora.notification;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.MongoWriteException;
import com.sun.net.httpserver.HttpServer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.events.enabled=false", "app.audit.enabled=false"})
@AutoConfigureMockMvc
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RUN_MONGODB_IT", matches = "(?i)true")
class NotificationMongoIntegrationTest {
    private static final String API = "/api/v1/notifications";
    private static final String KEY = UUID.randomUUID().toString();
    private static final String JWT_KEY = UUID.randomUUID().toString();
    private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");
    private static HttpServer identity;

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        identity = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        identity.createContext("/internal/v1/users/", exchange -> {
            try (exchange) {
                String id = exchange.getRequestURI().getPath().substring("/internal/v1/users/".length());
                int status = switch (id) {
                    case "3" -> 404;
                    case "4" -> 500;
                    case "10" -> 302;
                    case "11" -> 403;
                    default -> 200;
                };
                if (status == 302) exchange.getResponseHeaders().set("Location", "/internal/v1/users/1");
                if (!KEY.equals(exchange.getRequestHeaders().getFirst("X-Nexora-Service-Key"))) status = 403;
                String state = "2".equals(id) ? "DISABLED" : "ACTIVE";
                String body = switch (id) {
                    case "5" -> "{}";
                    case "6" -> "malformed";
                    case "7" -> "{\"id\":1,\"status\":\"ACTIVE\"}";
                    default -> "{\"id\":" + id + ",\"status\":\"" + state + "\",\"roles\":[\"REQUESTER\"]}";
                };
                byte[] data = body.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        identity.start();
        registry.add("app.identity.url", () -> "http://127.0.0.1:" + identity.getAddress().getPort());
        registry.add("app.security.jwt-secret", () -> JWT_KEY);
        registry.add("app.internal.service-key", () -> KEY);
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("notification_test"));
    }

    @AfterAll
    static void shutdown() {
        if (identity != null) identity.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired MongoTemplate mongo;
    @Autowired ObjectMapper json;

    private static RequestPostProcessor account(String subject) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of("ADMIN")));
    }

    private Document fixture(Object id, long recipient) {
        return new Document("_id", id).append("recipientId", recipient).append("ticketId", 51L)
                .append("eventKey", "TICKET_ASSIGNED:51:" + id)
                .append("type", "TICKET_ASSIGNED").append("title", "Ticket assigned")
                .append("message", "Repair light").append("read", false).append("createdAt", Date.from(CREATED));
    }

    @BeforeEach
    void seed() {
        var collection = mongo.getCollection("notifications");
        collection.deleteMany(new Document());
        collection.insertMany(List.of(fixture("older", 1).append("createdAt", Date.from(CREATED.minusSeconds(5))),
                fixture("a", 1).append("readAt", null),
                fixture("b", 1).append("read", true).append("readAt", Date.from(CREATED)),
                fixture("foreign", 8)));
    }

    @Test
    void limitsListAndUnreadCountToAuthenticatedRecipientEvenWithSpoofedHeaders() throws Exception {
        mvc.perform(get(API).with(account("1")).header("X-Nexora-User-Id", "8")
                        .param("recipientId", "8").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2)).andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.content[0].id").value("b"))
                .andExpect(jsonPath("$.content[0].read").value(true))
                .andExpect(jsonPath("$.content[1].id").value("a"))
                .andExpect(jsonPath("$.content[1].recipientId").value(1))
                .andExpect(jsonPath("$.content[1].type").value("TICKET_ASSIGNED"));
        mvc.perform(get(API).with(account("1")).param("page", "1").param("size", "2"))
                .andExpect(jsonPath("$.content[0].id").value("older"));
        mvc.perform(get(API).with(account("1")).param("unreadOnly", "true"))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.content[0].id").value("a"));
        mvc.perform(get(API + "/unread-count").with(account("1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(2));
        mvc.perform(get(API).with(account("9")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void rejectsAnonymousAndInvalidBearer() throws Exception {
        mvc.perform(get(API)).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/unauthenticated"));
        mvc.perform(patch(API + "/a/read").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "2", "3"})
    void invalidMissingOrDisabledAccountsCannotRead(String subject) throws Exception {
        mvc.perform(get(API).with(account(subject))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @ParameterizedTest
    @ValueSource(strings = {"4", "5", "6", "7", "10", "11"})
    void dependencyErrorsAndMismatchedIdentityFailClosed(String subject) throws Exception {
        mvc.perform(patch(API + "/a/read").with(account(subject)))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/dependency-unavailable"));
        assertThat(mongo.getCollection("notifications").find(new Document("_id", "a")).first().get("readAt")).isNull();
    }

    @Test
    void invalidFiltersAndPaginationKeepProblemDetails() throws Exception {
        mvc.perform(get(API).with(account("1")).param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/invalid-pagination"));
        mvc.perform(get(API).with(account("1")).param("unreadOnly", "unknown"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.unreadOnly").exists());
    }

    @Test
    void foreignAndAbsentNotificationsHaveSameNotFoundContract() throws Exception {
        for (String id : List.of("foreign", "missing")) {
            mvc.perform(patch(API + "/{id}/read", id).with(account("1")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("https://nexora.app/problems/resource-not-found"))
                    .andExpect(jsonPath("$.detail").value("Notification " + id + " does not exist"));
        }
        mvc.perform(get(API + "/unread-count").with(account("8")))
                .andExpect(jsonPath("$.unreadCount").value(1));
    }

    private String mark(String id) throws Exception {
        String body = mvc.perform(patch(API + "/{id}/read", id).with(account("1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.read").value(true)).andExpect(jsonPath("$.readAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("readAt").asText();
    }

    @Test
    void concurrentRetriesKeepTheOriginalReadTimestamp() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> read = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mark("a");
            };
            var first = workers.submit(read);
            var second = workers.submit(read);
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS))
                    .isEqualTo(mark("a"));
        }
        assertThat(Instant.parse(mark("b"))).isEqualTo(CREATED);
        mvc.perform(get(API + "/unread-count").with(account("1"))).andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    void supportsNativeObjectIdsAndUniqueSparseEventKeys() throws Exception {
        var collection = mongo.getCollection("notifications");
        ObjectId id = new ObjectId();
        collection.insertOne(fixture(id, 1));
        assertThat(mark(id.toHexString())).isEqualTo(mark(id.toHexString()));
        assertThatThrownBy(() -> collection.insertOne(fixture("duplicate", 1)
                .append("eventKey", "TICKET_ASSIGNED:51:a"))).isInstanceOf(MongoWriteException.class);
        collection.insertMany(List.of(new Document("_id", "legacy-1"), new Document("_id", "legacy-2")));
        assertThat(collection.listIndexes().into(new ArrayList<>()).stream().map(i -> i.getString("name")))
                .contains("idx_notification_recipient_time", "idx_notification_recipient_read_at",
                        "uq_notification_event_key", "uq_notification_legacy_sql_id");
    }
}
