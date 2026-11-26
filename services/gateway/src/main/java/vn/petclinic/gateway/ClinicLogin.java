package vn.petclinic.gateway;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

enum ClinicRole { SHOP, CUSTOMER }

record ClinicSession(String username, String csrfToken, ClinicRole role, boolean approved, boolean administrator,
                     @JsonIgnore long ownerId) {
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

    static ClinicSession start(HttpServletRequest request, String username, ClinicRole role,
                               boolean approved, boolean administrator, long ownerId) {
        if (request.getSession(false) != null) request.changeSessionId();
        var identity = new ClinicSession(username, UUID.randomUUID().toString(), role, approved, administrator, ownerId);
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
    record Credentials(String username, String password, ClinicRole role) {}
    record Registration(@NotNull ClinicRole role, @NotBlank @Pattern(regexp = "[a-zA-Z0-9][a-zA-Z0-9._-]{2,79}") String username,
                        @NotBlank @Size(min = 12, max = 128) String password,
                        @NotBlank @Size(max = 120) String displayName,
                        @Size(max = 32) String phone, @Size(max = 240) String address) {}
    record InternalRegistration(String username, String passwordHash, String displayName, String phone, String address) {}
    record StoredAccount(String passwordHash, Long ownerId, boolean approved) {}
    record Shop(String username, String displayName) {}
    record RegistrationResult(boolean approved) {}

    private final LoginAccount shop;
    private final LoginAccount customer;
    private final long customerOwnerId;
    private final Upstream upstream;
    private final ObjectMapper json;
    private final String customersUrl;
    private static final String ACCOUNT_PATH = "/api/internal/clinic-accounts";
    private final ReentrantLock registrationLock = new ReentrantLock();

    ClinicLogin(@Value("${clinic.login-username}") String shopUsername,
                @Value("${clinic.login-password-hash}") String shopHash,
                @Value("${clinic.customer-username}") String customerUsername,
                @Value("${clinic.customer-password-hash}") String customerHash,
                @Value("${clinic.customer-owner-id}") long customerOwnerId, Upstream upstream, ObjectMapper json,
                @Value("${clinic.customers-url}") String customersUrl) {
        shop = new LoginAccount(shopUsername, shopHash);
        customer = new LoginAccount(customerUsername, customerHash);
        if (customer.enabled() && customerOwnerId < 1) throw new IllegalArgumentException("Tài khoản người dùng cần ID chủ nuôi.");
        this.customerOwnerId = customerOwnerId;
        this.upstream = upstream;
        this.json = json;
        this.customersUrl = customersUrl;
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClinicSession> login(@RequestBody Credentials credentials, HttpServletRequest request) {
        var role = credentials.role() == null ? ClinicRole.SHOP : credentials.role();
        var account = role == ClinicRole.SHOP ? shop : customer;
        String username = credentials.username();
        boolean builtIn = account.isNamed(username);
        var stored = account.verify(credentials, () -> {
            if (builtIn) return account.configured;
            return findAccount(role, username);
        });
        long ownerId = builtIn && role == ClinicRole.CUSTOMER ? customerOwnerId : stored.ownerId() == null ? 0 : stored.ownerId();
        var session = ClinicSession.start(request, builtIn ? account.username : username.toLowerCase(Locale.ROOT), role,
                stored.approved(), builtIn && role == ClinicRole.SHOP, ownerId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RegistrationResult> register(@Valid @RequestBody Registration input) throws JsonProcessingException {
        var account = input.role() == ClinicRole.SHOP ? shop : customer;
        if (account.isNamed(input.username())) throw usernameExists();
        if (input.role() == ClinicRole.CUSTOMER
                && (input.phone() == null || input.phone().isBlank() || input.address() == null || input.address().isBlank()))
            throw ApiException.invalid("Nhập số điện thoại và địa chỉ.");
        if (!registrationLock.tryLock())
            throw new ApiException(429, "TOO_MANY_ATTEMPTS", "Đang xử lý đăng ký. Vui lòng thử lại.");
        try {
            var data = new InternalRegistration(input.username().toLowerCase(Locale.ROOT), LoginAccount.hash(input.password()),
                    input.displayName(), input.phone(), input.address());
            var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/" + input.role(), HttpMethod.POST,
                    MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(data));
            if (result.getStatusCode().value() == 409) throw usernameExists();
            if (result.getStatusCode().value() != 201) throw ApiException.invalid("Không thể tạo tài khoản với thông tin đã nhập.");
            return ResponseEntity.status(201).body(new RegistrationResult(input.role() == ClinicRole.CUSTOMER));
        } finally {
            registrationLock.unlock();
        }
    }

    @GetMapping("/pending-shops")
    Shop[] pendingShops(HttpServletRequest request) {
        requireAdministrator(request);
        return upstream.get(customersUrl, ACCOUNT_PATH + "/pending-shops", Shop[].class);
    }

    @PostMapping("/pending-shops/{username}")
    ResponseEntity<Void> approveShop(@PathVariable String username, HttpServletRequest request) {
        requireAdministrator(request);
        if (!validUsername(username)) throw ApiException.missing("Không tìm thấy đăng ký shop.");
        var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/pending-shops/" + username,
                HttpMethod.POST, null, null);
        if (result.getStatusCode().value() != 204) throw ApiException.missing("Không tìm thấy đăng ký shop.");
        return ResponseEntity.noContent().build();
    }

    private StoredAccount findAccount(ClinicRole role, String username) {
        if (!validUsername(username)) return null;
        try {
            return upstream.get(customersUrl, ACCOUNT_PATH + "/" + role + "/" + username.toLowerCase(Locale.ROOT), StoredAccount.class);
        } catch (ApiException error) {
            if (error.status == 404) return null;
            throw error;
        }
    }

    private static boolean validUsername(String username) {
        return username.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{2,79}");
    }

    private static void requireAdministrator(HttpServletRequest request) {
        var identity = ClinicSession.current(request);
        if (identity == null || !identity.administrator())
            throw new ApiException(403, "FORBIDDEN", "Chức năng này dành cho quản trị phòng khám.");
    }

    private static ApiException usernameExists() {
        return new ApiException(409, "USERNAME_EXISTS", "Tên đăng nhập này đã được sử dụng.");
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
}

final class LoginAccount {
    private static final int HASH_ITERATIONS = 600_000;
    private static final int HASH_BITS = 256;
    private static final int MAX_FAILURES = 8;
    private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(1);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] DUMMY_SALT = new byte[16];

    final String username;
    final ClinicLogin.StoredAccount configured;
    private final ReentrantLock verification = new ReentrantLock();
    private final ArrayDeque<Instant> failures = new ArrayDeque<>();

    LoginAccount(String username, String hash) {
        this.username = username;
        if (username.isBlank() && hash.isBlank()) {
            configured = null;
            return;
        }
        if (username.isBlank() || username.length() > 80) throw invalidConfiguration();
        decodeHash(hash);
        configured = new ClinicLogin.StoredAccount(hash, null, true);
    }

    private static byte[][] decodeHash(String hash) {
        var fields = hash.split(":", -1);
        if (fields.length != 2) throw invalidConfiguration();
        try {
            var salt = Base64.getDecoder().decode(fields[0]);
            var expected = Base64.getDecoder().decode(fields[1]);
            if (salt.length < 16 || expected.length != HASH_BITS / Byte.SIZE) throw invalidConfiguration();
            return new byte[][] {salt, expected};
        } catch (IllegalArgumentException invalidBase64) {
            throw invalidConfiguration();
        }
    }

    boolean enabled() {
        return configured != null;
    }

    boolean isNamed(String name) {
        return enabled() && username.equalsIgnoreCase(name);
    }

    ClinicLogin.StoredAccount verify(ClinicLogin.Credentials credentials, java.util.function.Supplier<ClinicLogin.StoredAccount> lookup) {
        if (credentials.username() == null || credentials.username().isBlank() || credentials.username().length() > 80
                || credentials.password() == null || credentials.password().isEmpty() || credentials.password().length() > 128) {
            throw ApiException.invalid("Nhập tên đăng nhập và mật khẩu.");
        }
        if (!verification.tryLock()) throw rateLimited();
        try {
            var cutoff = Instant.now().minus(ATTEMPT_WINDOW);
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(cutoff)) failures.removeFirst();
            if (failures.size() >= MAX_FAILURES) throw rateLimited();
            var stored = lookup.get();
            var fields = stored == null ? null : decodeHash(stored.passwordHash());
            var actual = derive(credentials.password(), fields == null ? DUMMY_SALT : fields[0]);
            if (fields == null || !MessageDigest.isEqual(fields[1], actual)) {
                failures.addLast(Instant.now());
                throw new ApiException(401, "UNAUTHORIZED", "Tên đăng nhập hoặc mật khẩu không đúng.");
            }
            failures.clear();
            return stored;
        } finally {
            verification.unlock();
        }
    }

    private static ApiException rateLimited() {
        return new ApiException(429, "TOO_MANY_ATTEMPTS", "Có quá nhiều lần thử. Hãy đợi một phút rồi thử lại.");
    }

    static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        var encoder = Base64.getEncoder();
        return encoder.encodeToString(salt) + ":" + encoder.encodeToString(derive(password, salt));
    }

    private static byte[] derive(String password, byte[] salt) {
        char[] chars = password.toCharArray();
        var spec = new PBEKeySpec(chars, salt, HASH_ITERATIONS, HASH_BITS);
        Arrays.fill(chars, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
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
