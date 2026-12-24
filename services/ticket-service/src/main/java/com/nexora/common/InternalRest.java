package com.nexora.common;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Internal reads only. Never forward the service credential to a redirect target. */
public final class InternalRest {
    private InternalRest() {}

    public static RestClient create(String url, String key) {
        if (key.isBlank() || key.length() < 32) {
            throw new IllegalArgumentException("INTERNAL_SERVICE_KEY must contain at least 32 characters");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("X-Nexora-Service-Key", key)
                .defaultStatusHandler(HttpStatusCode::is3xxRedirection, (request, response) -> {
                    throw new RestClientException("Unexpected internal redirect");
                })
                .requestInterceptor((request, body, next) -> {
                    var response = next.execute(request, body);
                    boolean safe = request.getMethod() == HttpMethod.GET
                            || (request.getMethod() == HttpMethod.POST
                            && request.getURI().getPath().equals("/internal/v1/references/validate-ticket"));
                    int status = response.getStatusCode().value();
                    if (!safe || (status != 502 && status != 503 && status != 504)) return response;
                    response.close();
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new RestClientException("Interrupted during retry", interrupted);
                    }
                    return next.execute(request, body);
                }).build();
    }
}
