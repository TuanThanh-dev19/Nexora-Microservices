package com.nexora.gateway;

import java.time.Instant;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Preserve the public health response shape when the monolith is absent. */
@Profile("compose")
@RestController
class StackHealthController {
    @GetMapping("/api/v1/public/health")
    HealthResponse health() {
        return new HealthResponse("UP", "api-gateway", Instant.now());
    }

    record HealthResponse(String status, String service, Instant timestamp) {}
}
