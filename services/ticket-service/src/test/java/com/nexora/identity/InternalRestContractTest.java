package com.nexora.identity;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.CatalogUnavailableException;
import com.nexora.identity.IdentityClient.IdentityUnavailableException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class InternalRestContractTest {
    private static final String USER = "{\"id\":7,\"roles\":[\"REQUESTER\"],\"status\":\"ACTIVE\"}";
    private final AtomicInteger calls = new AtomicInteger();
    private final String key = UUID.randomUUID().toString();
    private volatile int status = 200;
    private volatile String body = USER;
    private volatile boolean recover;
    private HttpServer server;
    private IdentityClient identity;
    private CatalogClient catalog;

    @BeforeEach
    void setup() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                int attempt = calls.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                int result = recover && attempt > 1 ? 200 : status;
                if (!key.equals(exchange.getRequestHeaders().getFirst("X-Nexora-Service-Key"))) result = 401;
                if (result == 302) exchange.getResponseHeaders().set("Location", "/redirected");
                if (result == 0) {
                    try { Thread.sleep(5000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return;
                }
                byte[] bytes = body.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(result, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        identity = new IdentityClient(url, key);
        catalog = new CatalogClient(url, key);
    }

    @AfterEach
    void shutdown() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {502, 503, 504})
    void recoversOnOneTransientRead(int code) {
        status = code;
        recover = true;
        assertEquals(7L, identity.get(7).id());
        assertEquals(2, calls.get());
    }

    @Test
    void onlyRetriesReadOnlyValidationOnce() {
        status = 503;
        assertThrows(CatalogUnavailableException.class, () -> catalog.validateTicket(4L, null));
        assertEquals(2, calls.get());
        assertThrows(CatalogUnavailableException.class, () -> catalog.locations(List.of(4L)));
        assertThrows(IdentityUnavailableException.class, () -> identity.resolveBatch(List.of(7L)));
        assertEquals(4, calls.get());
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 401, 403, 409, 422, 500})
    void neverFollowsRedirectsOrRetriesRejectedRequests(int code) {
        status = code;
        assertThrows(IdentityUnavailableException.class, () -> identity.get(7));
        assertEquals(1, calls.get());
    }

    @Test
    void missingUsersAreDistinctFromBrokenResponses() {
        status = 404;
        assertNull(identity.get(7));
        status = 200;
        assertThrows(IdentityUnavailableException.class, () -> identity.get(8));
        for (String invalid : List.of("", "{", "{}", "{\"id\":7,\"status\":\"ACTIVE\"}")) {
            body = invalid;
            assertThrows(IdentityUnavailableException.class, () -> identity.get(7));
        }
    }

    @Test
    void rejectsUnexpectedAndDuplicateIds() {
        body = "[" + USER + "]";
        assertThrows(IdentityUnavailableException.class, () -> identity.resolveBatch(List.of(8L)));
        body = "[" + USER + "," + USER + "]";
        assertThrows(IdentityUnavailableException.class, () -> identity.resolveBatch(List.of(7L)));
        body = "{\"location\":{\"id\":1}}";
        assertThrows(CatalogUnavailableException.class, () -> catalog.validateTicket(2L, null));
        assertThrows(CatalogUnavailableException.class, () -> catalog.validateTicket(1L, 3L));
        body = "{\"locations\":[{\"id\":1}],\"assets\":[]}";
        assertThrows(CatalogUnavailableException.class, () -> catalog.locations(List.of(2L)));
    }

    @Test
    void timesOutWithoutReplayingSlowRead() {
        status = 0;
        assertTimeout(Duration.ofMillis(4500),
                () -> assertThrows(IdentityUnavailableException.class, () -> identity.get(7)));
        assertEquals(1, calls.get());
    }
}
