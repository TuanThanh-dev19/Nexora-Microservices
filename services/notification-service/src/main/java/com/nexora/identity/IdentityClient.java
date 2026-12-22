package com.nexora.identity;

import com.nexora.common.InternalRest;
import org.springframework.beans.factory.annotation.Value;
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
        this.client = InternalRest.create(url, serviceKey);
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
                    .retrieve()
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
