package vn.petclinic.gateway;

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
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class Upstream {
    private final RestClient client;
    private final CloseableHttpClient http;
    private final byte[] secret;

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
        secret = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        client = RestClient.builder().requestFactory(factory).defaultHeader("X-API-Key", key)
                .requestInterceptor((request, body, execution) -> {
                    String workspace = WorkspaceContext.current();
                    if (workspace != null && !WorkspaceContext.MAIN_CLINIC.equals(workspace)) {
                        request.getHeaders().set(WorkspaceContext.HEADER, workspace);
                        request.getHeaders().set("X-API-Key", WorkspaceContext.key(secret, workspace));
                    }
                    return execution.execute(request, body);
                }).build();
    }

    boolean verifiesPetLink(String workspace, String code, String proof) {
        if (proof == null || !proof.matches("[a-f0-9]{64}")) return false;
        String expected = WorkspaceContext.key(secret, "pet:" + workspace + ":" + code);
        return java.security.MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                proof.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @PreDestroy
    void close() throws IOException {
        http.close();
    }

    <T> T get(String base, String path, Class<T> type) {
        try {
            T result = client.get().uri(URI.create(base + path)).retrieve().body(type);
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

    ResponseEntity<byte[]> exchange(String base, String path, HttpMethod method, String contentType, byte[] body) {
        try {
            var request = client.method(method).uri(URI.create(base + path));
            if (contentType != null) request.header("Content-Type", contentType);
            if (body != null && body.length > 0) request.body(body);
            return request.exchange((req, res) -> {
                int status = res.getStatusCode().value();
                if (status == 504) throw timeout();
                if (status >= 500 || status == 401 || (status >= 300 && status < 400)) throw unavailable();
                var result = ResponseEntity.status(status);
                var headers = res.getHeaders();
                if (headers.getContentType() != null) result.contentType(headers.getContentType());
                String disposition = headers.getFirst("Content-Disposition");
                if (disposition != null) result.header("Content-Disposition", disposition);
                return result.body(res.getBody().readAllBytes());
            });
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
