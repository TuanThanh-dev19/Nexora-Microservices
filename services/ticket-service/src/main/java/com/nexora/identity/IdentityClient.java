package com.nexora.identity;

import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.ResourceAccessException;

@Component
public class IdentityClient {

    private final RestClient client;

    public IdentityClient(@Value("${app.identity.url}") String url,
            @Value("${app.internal.service-key}") String serviceKey) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().baseUrl(url).requestFactory(requests)
                .defaultHeader("X-Nexora-Service-Key", serviceKey).build();
    }

    public UserIdentity get(long id) {
        try {
            return client.get().uri("/internal/v1/users/{id}", id).retrieve().body(UserIdentity.class);
        } catch (RestClientResponseException response) {
            if (response.getStatusCode().value() == 404) return null;
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (ResourceAccessException connection) {
            throw new IdentityUnavailableException(null);
        }
    }

    public List<UserIdentity> resolveBatch(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 200) {
            java.util.ArrayList<UserIdentity> all = new java.util.ArrayList<>();
            for (int from = 0; from < ids.size(); from += 200) {
                all.addAll(resolveBatch(ids.subList(from, Math.min(from + 200, ids.size()))));
            }
            return all;
        }
        try {
            List<UserIdentity> result = client.post().uri("/internal/v1/users/resolve-batch")
                    .body(new BatchRequest(ids)).retrieve()
                    .body(new ParameterizedTypeReference<List<UserIdentity>>() {});
            return result == null ? List.of() : result;
        } catch (RestClientResponseException response) {
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (ResourceAccessException connection) {
            throw new IdentityUnavailableException(null);
        }
    }

    public List<UserIdentity> technicians() {
        try {
            List<UserIdentity> result = client.get().uri("/internal/v1/users/technicians")
                    .retrieve().body(new ParameterizedTypeReference<List<UserIdentity>>() {});
            return result == null ? List.of() : result;
        } catch (RestClientResponseException response) {
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (ResourceAccessException connection) {
            throw new IdentityUnavailableException(null);
        }
    }

    public record BatchRequest(List<Long> ids) {}
    public record UserIdentity(Long id, String email, String fullName, String status,
            List<String> roles, Long version) {}

    public static class IdentityUnavailableException extends RuntimeException {
        public IdentityUnavailableException(HttpStatusCode upstreamStatus) {
            super("Identity service unavailable" + (upstreamStatus == null ? "" : ": " + upstreamStatus.value()));
        }
    }
}
