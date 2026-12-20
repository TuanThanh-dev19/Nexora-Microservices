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
        request.addHeader("Authorization", "Bearer token");
        AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();

        new StripInternalHeadersFilter().doFilter(request, new MockHttpServletResponse(),
                (wrapped, response) -> forwarded.set((HttpServletRequest) wrapped));

        assertThat(forwarded.get().getHeader("x-nexora-user-id")).isNull();
        assertThat(Collections.list(forwarded.get().getHeaders("X-Nexora-User-Id"))).isEmpty();
        assertThat(Collections.list(forwarded.get().getHeaderNames()))
                .contains("Authorization").doesNotContain("X-Nexora-User-Id");
        assertThat(forwarded.get().getHeader("Authorization")).isEqualTo("Bearer token");
    }
}
