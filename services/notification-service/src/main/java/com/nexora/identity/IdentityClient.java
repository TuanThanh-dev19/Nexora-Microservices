package com.nexora.identity;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class IdentityClient {
    private final RestClient client;

    public IdentityClient(@Value("${app.identity.url}") String url,
                          @Value("${app.internal.service-key}") String serviceKey) {
        if (serviceKey.isBlank() || serviceKey.length() < 32) {
            throw new IllegalArgumentException("INTERNAL_SERVICE_KEY must contain at least 32 characters");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("X-Nexora-Service-Key", serviceKey).build();
    }

    // A signed JWT identifies the caller. Identity remains the authority on account status.
    public long activeRecipient(Jwt jwt) {
        long subject;
        try {
            subject = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException invalid) {
            throw new BadCredentialsException("Invalid subject");
        }
        if (subject <= 0) throw new BadCredentialsException("Invalid subject");

        UserState current;
        try {
            current = client.get().uri("/internal/v1/users/{id}", subject)
                    .retrieve().onStatus(HttpStatusCode::is3xxRedirection,
                            (request, response) -> { throw new IdentityUnavailableException(); })
                    .body(UserState.class);
        } catch (HttpClientErrorException.NotFound missing) {
            throw new BadCredentialsException("Unknown account");
        } catch (RestClientException failure) {
            throw new IdentityUnavailableException();
        }
        if (current == null || current.id() == null || current.id() != subject || current.status() == null) {
            throw new IdentityUnavailableException();
        }
        if (!"ACTIVE".equals(current.status())) throw new BadCredentialsException("Inactive account");
        return subject;
    }

    private record UserState(Long id, String status) {}

    public static class IdentityUnavailableException extends RuntimeException {}
}
