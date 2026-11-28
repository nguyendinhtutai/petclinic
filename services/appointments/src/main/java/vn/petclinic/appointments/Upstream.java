package vn.petclinic.appointments;

import java.net.URI;
import java.net.SocketTimeoutException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class Upstream {
    private final RestClient client;
    private final CloseableHttpClient http;

    Upstream(@Value("${clinic.api-key}") String key) {
        var socketTimeout = Timeout.ofSeconds(3);
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(socketTimeout).setSocketTimeout(socketTimeout).build())
                .build();
        http = HttpClients.custom().setConnectionManager(connections)
                .disableAutomaticRetries().disableRedirectHandling().build();
        var factory = new HttpComponentsClientHttpRequestFactory(http);
        factory.setConnectionRequestTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(3));
        byte[] secret = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        client = RestClient.builder().requestFactory(factory).defaultHeader("X-API-Key", key)
                .requestInterceptor((request, body, execution) -> {
                    String workspace = WorkspaceContext.current();
                    if (workspace != null) {
                        request.getHeaders().set(WorkspaceContext.HEADER, workspace);
                        request.getHeaders().set("X-API-Key", WorkspaceContext.key(secret, workspace));
                    }
                    return execution.execute(request, body);
                }).build();
    }

    @PreDestroy
    void close() throws IOException {
        http.close();
    }

    <T> T get(String base, String path, Class<T> type) {
        return read(client.get().uri(URI.create(base + path)), type);
    }

    <T> T put(String base, String path, Object payload, Class<T> type) {
        return read(client.put().uri(URI.create(base + path))
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(payload), type);
    }

    private static <T> T read(RestClient.RequestHeadersSpec<?> request, Class<T> type) {
        try {
            T result = request.retrieve().body(type);
            if (result == null) throw unavailable();
            return result;
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404) throw ApiException.missing("Không tìm thấy dữ liệu liên quan.");
            if (error.getStatusCode().value() == 504) throw timeout();
            throw unavailable();
        } catch (RestClientException error) {
            throw network(error);
        }
    }

    private static ApiException network(RestClientException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) return timeout();
        }
        return unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(503, "UPSTREAM_UNAVAILABLE", "Dịch vụ liên quan hiện không khả dụng.");
    }

    private static ApiException timeout() {
        return new ApiException(504, "UPSTREAM_TIMEOUT", "Dịch vụ liên quan phản hồi quá thời gian cho phép.");
    }
}
