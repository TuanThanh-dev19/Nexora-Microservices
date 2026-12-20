package com.nexora.catalog;

import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CatalogClient {
    private final RestClient client;

    public CatalogClient(@Value("${app.catalog.url}") String url,
            @Value("${app.internal.service-key}") String serviceKey) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().baseUrl(url).requestFactory(requests)
                .defaultHeader("X-Nexora-Service-Key", serviceKey).build();
    }

    public List<LocationReference> locations(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 200) {
            java.util.ArrayList<LocationReference> all = new java.util.ArrayList<>();
            for (int from = 0; from < ids.size(); from += 200)
                all.addAll(locations(ids.subList(from, Math.min(from + 200, ids.size()))));
            return all;
        }
        try {
            ReferenceBatch result = client.post().uri("/internal/v1/references/resolve-batch")
                    .body(new BatchRequest(ids, List.of())).retrieve().body(ReferenceBatch.class);
            return result == null ? List.of() : result.locations();
        } catch (RestClientException exception) {
            throw new CatalogUnavailableException();
        }
    }

    public record BatchRequest(List<Long> locationIds, List<Long> assetIds) {}
    public record ReferenceBatch(List<LocationReference> locations, List<Object> assets) {}
    public record LocationReference(Long id, String code, String name, String type,
            Long parentId, boolean active) {}

    public static class CatalogUnavailableException extends RuntimeException {
        public CatalogUnavailableException() { super("Catalog service is temporarily unavailable."); }
    }
}
