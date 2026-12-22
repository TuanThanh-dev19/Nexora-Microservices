package com.nexora.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.HttpServletRequest;

class StripInternalHeadersFilterTest {
    @Test
    void removesInternalHeadersButPreservesAuthorization() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Nexora-User-Id", "spoofed");
        request.addHeader("x-NEXORA-service-KEY", "external");
        request.addHeader("Authorization", "Bearer token");
        AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();

        new StripInternalHeadersFilter().doFilter(request, new MockHttpServletResponse(),
                (wrapped, response) -> forwarded.set((HttpServletRequest) wrapped));

        assertThat(forwarded.get().getHeader("x-nexora-user-id")).isNull();
        assertThat(forwarded.get().getHeader("X-Nexora-Service-Key")).isNull();
        assertThat(Collections.list(forwarded.get().getHeaders("X-Nexora-Service-Key"))).isEmpty();
        assertThat(Collections.list(forwarded.get().getHeaders("X-Nexora-User-Id"))).isEmpty();
        assertThat(Collections.list(forwarded.get().getHeaderNames()))
                .contains("Authorization").doesNotContain("X-Nexora-User-Id", "x-NEXORA-service-KEY");
        assertThat(forwarded.get().getHeader("Authorization")).isEqualTo("Bearer token");
    }
}
