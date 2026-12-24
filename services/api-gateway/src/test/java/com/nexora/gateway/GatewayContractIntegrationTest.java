package com.nexora.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Execution(ExecutionMode.SAME_THREAD)
class GatewayContractIntegrationTest {
    private static final String KEY = UUID.randomUUID().toString();
    private static final String ORIGIN = "http://localhost:5173";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final List<HttpServer> SERVERS = new ArrayList<>();
    private static final ConcurrentLinkedQueue<Call> CALLS = new ConcurrentLinkedQueue<>();
    private static volatile Reply reply;

    private record Call(String service, String method, String target, String auth, String internal, byte[] body) {}
    private record Reply(int status, String type, byte[] body) {}

    @LocalServerPort
    int port;
    private String bearer;

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) throws IOException {
        registry.add("app.security.jwt-secret", () -> KEY);
        registry.add("app.cors.allowed-origins", () -> ORIGIN);
        for (String name : List.of("IDENTITY_SERVICE", "CATALOG_SERVICE", "TICKET_SERVICE",
                "NOTIFICATION_SERVICE", "MONOLITH")) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    var headers = exchange.getRequestHeaders();
                    CALLS.add(new Call(name, exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                            headers.getFirst("Authorization"), headers.getFirst("X-Nexora-User-Id"),
                            exchange.getRequestBody().readAllBytes()));
                    Reply current = reply;
                    if (current.status() == 0) {
                        return; // Disconnect before sending HTTP headers.
                    }
                    exchange.getResponseHeaders().set("Content-Type", current.type());
                    if (current.status() == 201) {
                        exchange.getResponseHeaders().set("Location", "/api/v1/tickets/42");
                    }
                    exchange.sendResponseHeaders(current.status(), current.body().length);
                    exchange.getResponseBody().write(current.body());
                }
            });
            server.start();
            SERVERS.add(server);
            registry.add(name + "_URL", () -> "http://127.0.0.1:" + server.getAddress().getPort());
        }
    }

    @AfterAll
    static void shutdown() {
        SERVERS.forEach(server -> server.stop(0));
        CLIENT.close();
    }

    @BeforeEach
    void authenticate() throws Exception {
        CALLS.clear();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),
                new JWTClaimsSet.Builder().subject("42").build());
        jwt.sign(new MACSigner(KEY));
        bearer = "Bearer " + jwt.serialize();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(10));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws Exception {
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    // Independent ownership matrix. A newly documented resource must be classified explicitly.
    private String owner(String path) {
        String[] segments = path.substring("/api/v1/".length()).split("/");
        return switch (segments[0].equals("admin") ? segments[1] : segments[0]) {
            case "auth", "users" -> "IDENTITY_SERVICE";
            case "locations", "equipment-types", "assets" -> "CATALOG_SERVICE";
            case "categories", "form-versions", "skills", "sla-policies", "technicians",
                    "tickets", "dashboard", "reports" -> "TICKET_SERVICE";
            case "notifications" -> "NOTIFICATION_SERVICE";
            case "public" -> "MONOLITH";
            default -> throw new AssertionError("Unclassified path " + path);
        };
    }

    @TestFactory
    List<DynamicTest> routesOpenApiOperations() throws IOException {
        var baseline = Path.of("../../tests/contracts/openapi-monolith.json");
        var paths = JSON.readTree(baseline.toFile()).required("paths");
        List<DynamicTest> tests = new ArrayList<>();
        paths.fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
            String method = operation.getKey().toUpperCase(java.util.Locale.ROOT);
            String template = path.getKey();
            var responses = operation.getValue().required("responses");
            int status = responses.has("201") ? 201 : responses.has("200") ? 200 : 400;
            tests.add(DynamicTest.dynamicTest(method + " " + template, () -> verifyRoute(method, template, status)));
        }));
        assertThat(tests).isNotEmpty();
        return tests;
    }

    private void verifyRoute(String method, String template, int status) throws Exception {
        String target = template.replaceAll("\\{[^}]+}", "42") + "?q=a%2Bb%20c&sort=id&sort=name";
        boolean anonymous = template.equals("/api/v1/auth/login") || template.equals("/api/v1/public/health");
        byte[] body = method.equals("GET") ? new byte[0] : "{\"version\":2}".getBytes(UTF_8);
        var builder = request(target).method(method, HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/json").header("X-Nexora-User-Id", "123");
        if (!anonymous) {
            builder.header("Authorization", bearer);
        }
        reply = new Reply(status, status >= 400 ? "application/problem+json" : "application/json",
                ("{\"status\":" + status + "}").getBytes(UTF_8));
        var response = send(builder);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).isEqualTo(reply.body());
        if (status == 201) {
            assertThat(response.headers().firstValue("Location")).contains("/api/v1/tickets/42");
        }
        assertThat(CALLS).hasSize(1);
        Call call = CALLS.remove();
        assertThat(call.service()).isEqualTo(owner(template));
        assertThat(call.method()).isEqualTo(method);
        assertThat(call.target()).isEqualTo(target);
        assertThat(call.auth()).isEqualTo(anonymous ? null : bearer);
        assertThat(call.internal()).isNull();
        assertThat(call.body()).isEqualTo(body);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 413, 415, 422, 500, 502, 503, 504})
    void preservesUpstreamProblemDetails(int status) throws Exception {
        reply = new Reply(status, "application/problem+json",
                ("{\"status\":" + status + ",\"fieldErrors\":{\"title\":\"required\"}}").getBytes(UTF_8));
        var response = send(request("/api/v1/tickets/42").header("Authorization", bearer));
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith(reply.type());
        assertThat(response.body()).isEqualTo(reply.body());
    }

    @Test
    void reportsUnavailableServiceWithoutLeakingDetailsOrFallingBack() throws Exception {
        reply = new Reply(0, "", new byte[0]);
        String path = "/api/v1/notifications/42/read";
        var response = send(request(path + "?probe=private").header("Authorization", bearer)
                .method("PATCH", HttpRequest.BodyPublishers.noBody()));
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        var problem = JSON.readTree(response.body());
        assertThat(problem.required("type").asText()).isEqualTo("https://nexora.app/problems/service-unavailable");
        assertThat(problem.required("status").asInt()).isEqualTo(503);
        assertThat(problem.required("instance").asText()).isEqualTo(path);
        assertThat(problem.toString()).doesNotContain("127.0.0.1", bearer, "private", "Exception");
        assertThat(CALLS).extracting(Call::service).containsExactly("NOTIFICATION_SERVICE");
    }

    @Test
    void protectsTicketsAndKeepsInternalApisPrivate() throws Exception {
        String path = "/api/v1/tickets";
        for (var builder : List.of(request(path), request(path).header("Authorization", "Bearer invalid"))) {
            var response = send(builder);
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            var problem = JSON.readTree(response.body());
            assertThat(problem.required("status").asInt()).isEqualTo(401);
            assertThat(problem.required("instance").asText()).isEqualTo(path);
        }
        assertThat(send(request("/internal/v1/references").header("Authorization", bearer)).statusCode())
                .isEqualTo(404);
        assertThat(CALLS).isEmpty();
    }

    @Test
    void handlesFrontendPreflightLocally() throws Exception {
        var response = send(request("/api/v1/tickets").method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type"));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains(ORIGIN);
        assertThat(CALLS).isEmpty();
    }
}
