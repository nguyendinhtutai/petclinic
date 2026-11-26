package vn.petclinic.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

record ClinicSession(String username, String csrfToken) {
    private static final String ATTRIBUTE = ClinicSession.class.getName();

    static ClinicSession current(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) return null;
        try {
            return (ClinicSession) session.getAttribute(ATTRIBUTE);
        } catch (IllegalStateException expired) {
            return null;
        }
    }

    static ClinicSession start(HttpServletRequest request, String username) {
        if (request.getSession(false) != null) request.changeSessionId();
        var identity = new ClinicSession(username, UUID.randomUUID().toString());
        request.getSession(true).setAttribute(ATTRIBUTE, identity);
        return identity;
    }

    boolean acceptsCsrfToken(String token) {
        return token != null && MessageDigest.isEqual(csrfToken.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }
}

@RestController
@RequestMapping("/api/auth")
class ClinicLogin {
    private static final int HASH_ITERATIONS = 600_000;
    private static final int HASH_BITS = 256;
    private static final int MAX_FAILURES = 8;
    private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(1);

    record Credentials(String username, String password) {}

    private final String username;
    private final byte[] salt;
    private final byte[] expected;
    private final ReentrantLock verification = new ReentrantLock();
    private final ArrayDeque<Instant> failures = new ArrayDeque<>();

    ClinicLogin(@Value("${clinic.login-username}") String username, @Value("${clinic.login-password-hash}") String hash) {
        this.username = username;
        if (username.isBlank() && hash.isBlank()) {
            salt = null;
            expected = null;
            return;
        }
        var fields = hash.split(":", -1);
        if (username.isBlank() || username.length() > 80 || fields.length != 2)
            throw invalidConfiguration();
        try {
            salt = Base64.getDecoder().decode(fields[0]);
            expected = Base64.getDecoder().decode(fields[1]);
        } catch (IllegalArgumentException invalidBase64) {
            throw invalidConfiguration();
        }
        if (salt.length < 16 || expected.length != HASH_BITS / Byte.SIZE) throw invalidConfiguration();
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClinicSession> login(@RequestBody Credentials credentials, HttpServletRequest request) {
        if (expected == null) throw new ApiException(503, "LOGIN_UNAVAILABLE", "Phòng khám chưa cấu hình tài khoản.");
        if (credentials.username() == null || credentials.username().isBlank() || credentials.username().length() > 80
                || credentials.password() == null || credentials.password().isEmpty() || credentials.password().length() > 128) {
            throw ApiException.invalid("Nhập tên đăng nhập và mật khẩu.");
        }
        if (!verification.tryLock()) throw rateLimited();
        try {
            var cutoff = Instant.now().minus(ATTEMPT_WINDOW);
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(cutoff)) failures.removeFirst();
            if (failures.size() >= MAX_FAILURES) throw rateLimited();
            boolean passwordMatches = matches(credentials.password());
            if (!passwordMatches || !username.equals(credentials.username())) {
                failures.addLast(Instant.now());
                throw new ApiException(401, "UNAUTHORIZED", "Tên đăng nhập hoặc mật khẩu không đúng.");
            }
            failures.clear();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ClinicSession.start(request, username));
        } finally {
            verification.unlock();
        }
    }

    @GetMapping("/session")
    ClinicSession session(HttpServletRequest request) {
        var identity = ClinicSession.current(request);
        if (identity == null) throw new ApiException(401, "UNAUTHORIZED", "Vui lòng đăng nhập.");
        return identity;
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest request) {
        if (ClinicSession.current(request) == null) throw new ApiException(401, "UNAUTHORIZED", "Vui lòng đăng nhập.");
        request.getSession(false).invalidate();
        return ResponseEntity.noContent().build();
    }

    private static ApiException rateLimited() {
        return new ApiException(429, "TOO_MANY_ATTEMPTS", "Có quá nhiều lần thử. Hãy đợi một phút rồi thử lại.");
    }

    private boolean matches(String password) {
        char[] chars = password.toCharArray();
        var spec = new PBEKeySpec(chars, salt, HASH_ITERATIONS, HASH_BITS);
        Arrays.fill(chars, '\0');
        try {
            var actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return MessageDigest.isEqual(expected, actual);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Không thể xác minh mật khẩu.", error);
        } finally {
            spec.clearPassword();
        }
    }

    private static IllegalArgumentException invalidConfiguration() {
        return new IllegalArgumentException("Cấu hình tài khoản phòng khám không hợp lệ.");
    }
}
