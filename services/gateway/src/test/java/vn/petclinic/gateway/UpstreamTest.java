package vn.petclinic.gateway;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class UpstreamTest {
    @Test
    void mapsStalledResponseBodyToTimeout() throws Exception {
        var release = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            try (var out = exchange.getResponseBody()) {
                out.write('[');
                out.flush();
                if (release.await(10, TimeUnit.SECONDS)) out.write(']');
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var upstream = new Upstream("CHANGE_ME");
        try {
            var base = "http://127.0.0.1:" + server.getAddress().getPort();
            var error = catchThrowableOfType(ApiException.class,
                    () -> upstream.exchange(base, "/slow", HttpMethod.GET, null, null));
            assertThat(error.status).isEqualTo(504);
            assertThat(error.code).isEqualTo("UPSTREAM_TIMEOUT");
        } finally {
            release.countDown();
            upstream.close();
            server.stop(0);
        }
    }
}
