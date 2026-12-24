package com.nexora.ticket.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.AssetReference;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.catalog.CatalogClient.ReferenceBatch;
import com.nexora.category.entity.CategoryFormVersion;
import com.nexora.category.entity.IncidentCategory;
import com.nexora.common.domain.Priority;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.entity.Ticket;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class TicketSummaryResolverTest {
    private final ObjectMapper json = new ObjectMapper();
    private final IncidentCategory category = new IncidentCategory("IT", "IT");
    private final CategoryFormVersion form = new CategoryFormVersion(category, 1);

    private Ticket ticket(long id) {
        return new Ticket("T-" + id, id, category, form, id, 5L, "Title", "Description", Priority.NORMAL);
    }

    @Test
    void exportBatchesUniqueIdsAndPreservesRowOrderWithoutLookingUpAssets() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var locations = new CopyOnWriteArrayList<Integer>();
        var reporters = new CopyOnWriteArrayList<Integer>();
        var assets = new CopyOnWriteArrayList<Long>();
        server.createContext("/internal/v1/references/resolve-batch", exchange -> {
            var request = json.readValue(exchange.getRequestBody(), CatalogClient.BatchRequest.class);
            locations.add(request.locationIds().size());
            assets.addAll(request.assetIds());
            respond(exchange, new ReferenceBatch(request.locationIds().stream().map(this::location).toList(),
                    List.of()));
        });
        server.createContext("/internal/v1/users/resolve-batch", exchange -> {
            var ids = json.readValue(exchange.getRequestBody(), IdentityClient.BatchRequest.class).ids();
            reporters.add(ids.size());
            respond(exchange, ids.stream().map(this::user).toList());
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String key = UUID.randomUUID().toString();
            var resolver = new TicketSummaryResolver(new IdentityClient(url, key), new CatalogClient(url, key));
            var rows = LongStream.concat(LongStream.rangeClosed(1, 201), LongStream.of(1))
                    .mapToObj(this::ticket).toList();
            var result = resolver.resolveForExport(rows);
            assertThat(locations).containsExactly(200, 1);
            assertThat(reporters).containsExactly(200, 1);
            assertThat(assets).isEmpty();
            assertThat(result).hasSize(202);
            assertThat(result.get(200).location().name()).isEqualTo("Room 201");
            assertThat(result.get(200).reporter().fullName()).isEqualTo("User 201");
            assertThat(result.get(201)).isEqualTo(result.get(0));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pageFailsIfRequiredReferencesAreMissing() {
        var identity = mock(IdentityClient.class);
        var catalog = mock(CatalogClient.class);
        var resolver = new TicketSummaryResolver(identity, catalog);
        var rows = List.of(ticket(2));
        var ids = List.of(2L);
        var assetIds = List.of(5L);
        var asset = new AssetReference(5L, "PC", "ACTIVE", 2L, 1L, 0L);
        when(catalog.resolveBatch(ids, assetIds)).thenReturn(
                new ReferenceBatch(List.of(location(2L)), List.of(asset)),
                new ReferenceBatch(List.of(), List.of(asset)),
                new ReferenceBatch(List.of(location(2L)), List.of()));
        assertThatThrownBy(() -> resolver.resolvePage(rows))
                .isInstanceOf(IdentityClient.IdentityUnavailableException.class);
        when(identity.resolveBatch(ids)).thenReturn(List.of(user(2L)));
        assertThatThrownBy(() -> resolver.resolvePage(rows))
                .isInstanceOf(CatalogClient.CatalogUnavailableException.class);
        assertThatThrownBy(() -> resolver.resolvePage(rows))
                .isInstanceOf(CatalogClient.CatalogUnavailableException.class);
    }

    private LocationReference location(Long id) {
        return new LocationReference(id, "R" + id, "Room " + id, "ROOM", null, true);
    }

    private UserIdentity user(Long id) {
        return new UserIdentity(id, null, "User " + id, "ACTIVE", List.of(), 0L);
    }

    private void respond(HttpExchange exchange, Object body) throws IOException {
        try (exchange) {
            byte[] bytes = json.writeValueAsBytes(body);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
