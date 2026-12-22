package com.nexora.identity;

import java.util.List;

import com.nexora.common.InternalRest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class IdentityClient {

    private final RestClient client;

    public IdentityClient(@Value("${app.identity.url}") String url,
            @Value("${app.internal.service-key}") String serviceKey) {
        this.client = InternalRest.create(url, serviceKey);
    }

    public UserIdentity get(long id) {
        try {
            UserIdentity user = client.get().uri("/internal/v1/users/{id}", id).retrieve().body(UserIdentity.class);
            if (!valid(user) || user.id() != id) throw new IdentityUnavailableException(null);
            return user;
        } catch (RestClientResponseException response) {
            if (response.getStatusCode().value() == 404) return null;
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (RestClientException failure) {
            throw new IdentityUnavailableException(null);
        }
    }

    public List<UserIdentity> resolveBatch(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        ids = ids.stream().distinct().toList();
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
            return checked(result, java.util.Set.copyOf(ids));
        } catch (RestClientResponseException response) {
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (RestClientException failure) {
            throw new IdentityUnavailableException(null);
        }
    }

    public List<UserIdentity> technicians() {
        try {
            List<UserIdentity> result = client.get().uri("/internal/v1/users/technicians")
                    .retrieve().body(new ParameterizedTypeReference<List<UserIdentity>>() {});
            return checked(result, null);
        } catch (RestClientResponseException response) {
            throw new IdentityUnavailableException(response.getStatusCode());
        } catch (RestClientException failure) {
            throw new IdentityUnavailableException(null);
        }
    }

    private static boolean valid(UserIdentity user) {
        return user != null && user.id() != null && user.id() > 0 && user.status() != null
                && user.roles() != null && user.roles().stream().noneMatch(role -> role == null || role.isBlank());
    }

    private static List<UserIdentity> checked(List<UserIdentity> rows, java.util.Set<Long> requested) {
        if (rows == null) throw new IdentityUnavailableException(null);
        var seen = new java.util.HashSet<Long>();
        for (var row : rows) {
            if (!valid(row) || !seen.add(row.id()) || (requested != null && !requested.contains(row.id()))) {
                throw new IdentityUnavailableException(null);
            }
        }
        return rows;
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
