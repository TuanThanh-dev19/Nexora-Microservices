package com.nexora.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.nexora.common.exception.ResourceNotFoundException;
import com.sun.net.httpserver.HttpServer;

class CatalogClientContractTest {
    private HttpServer server;
    private CatalogClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/references/validate-ticket", exchange -> {
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals("service-key-for-local-contract-test", exchange.getRequestHeaders()
                    .getFirst("X-Nexora-Service-Key"));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("\"locationId\":999")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                respond(exchange, """
                        {"location":{"id":4,"code":"ROOM-4","name":"Room 4",
                          "type":"ROOM","parentId":3,"active":true},
                         "asset":{"id":8,"assetCode":"ASSET-8","status":"ACTIVE",
                          "locationId":4,"equipmentTypeId":2,"version":7}}
                        """);
            }
            exchange.close();
        });
        server.createContext("/internal/v1/references/resolve-batch", exchange -> {
            assertEquals("POST", exchange.getRequestMethod());
            respond(exchange, """
                    {"locations":[{"id":4,"code":"ROOM-4","name":"Room 4",
                      "type":"ROOM","parentId":3,"active":true}],
                     "assets":[{"id":8,"assetCode":"ASSET-8","status":"ACTIVE",
                      "locationId":4,"equipmentTypeId":2,"version":7}]}
                    """);
            exchange.close();
        });
        server.start();
        client = new CatalogClient("http://127.0.0.1:" + server.getAddress().getPort(),
                "service-key-for-local-contract-test");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void validatesTicketReferencesAndReadsTypedBatch() {
        var references = client.validateTicket(4L, 8L);
        assertEquals(4L, references.location().id());
        assertEquals(3L, references.location().parentId());
        assertEquals(8L, references.asset().id());
        assertEquals(7L, references.asset().version());

        var batch = client.resolveBatch(java.util.List.of(4L), java.util.List.of(8L));
        assertEquals("ROOM-4", batch.locations().getFirst().code());
        assertEquals("ASSET-8", batch.assets().getFirst().assetCode());
    }

    @Test
    void mapsMissingReferenceToNotFound() {
        assertThrows(ResourceNotFoundException.class, () -> client.validateTicket(999L, null));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
