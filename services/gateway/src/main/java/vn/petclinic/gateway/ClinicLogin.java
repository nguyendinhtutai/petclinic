package vn.petclinic.gateway;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

enum ClinicRole { SHOP, CUSTOMER }

record ClinicSession(String username, String csrfToken, ClinicRole role, boolean approved,
                     @JsonIgnore long ownerId, @JsonIgnore String workspaceKey) {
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
                               boolean approved, long ownerId, String workspaceKey) {
        if (request.getSession(false) != null) request.changeSessionId();
        var identity = new ClinicSession(username, UUID.randomUUID().toString(), role, approved, ownerId, workspaceKey);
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
    record Registration(@NotNull ClinicRole role, @Pattern(regexp = "[a-zA-Z0-9][a-zA-Z0-9._-]{2,79}") String username,
                        @NotBlank @Pattern(regexp = "(?=.*[a-zA-Z])(?=.*[0-9]).{6,128}") String password,
                        @NotBlank @Size(max = 120) String displayName,
                        @NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 32) String phone, @Size(max = 240) String address) {}
    record InternalRegistration(String username, String passwordHash, String displayName, String email,
                                String phone, String address) {}
    record StoredAccount(String passwordHash, Long ownerId, boolean approved, String username, String email,
                         String displayName, String googleSubject, String workspaceKey) {
        StoredAccount(String passwordHash, Long ownerId, boolean approved) {
            this(passwordHash, ownerId, approved, null, null, null, null, null);
        }
    }
    record GoogleCredentials(@NotBlank @Size(max = 8192) String credential,
                             @Size(max = 120) String displayName, @Size(max = 32) String phone,
                             @Size(max = 240) String address, ClinicRole role) {}
    record GoogleLinkCredentials(@NotBlank @Size(max = 8192) String credential,
                                 @NotBlank @Size(max = 254) String username,
                                 @NotBlank @Size(max = 128) String password, ClinicRole role) {}
    record GoogleProfileRequired(String email, String displayName) {}
    record PasswordResetRequest(@NotBlank @Email @Size(max = 254) String email, ClinicRole role) {}
    record PasswordResetCompletion(@NotBlank @Size(max = 128) String token,
                                   @NotBlank @Pattern(regexp = "(?=.*[a-zA-Z])(?=.*[0-9]).{6,128}") String password,
                                   @Pattern(regexp = "[0-9]{6}") String code) {}
    record PasswordResetChallenge(String token) {}
    record PasswordResetIssue(String email, String tokenHash, ClinicRole role, String codeHash) {}
    record PasswordResetTarget(String email, String displayName) {}
    record PasswordResetToken(String tokenHash, String passwordHash, String codeHash) {}
    record InternalGoogleRegistration(String subject, String email, String displayName, String phone, String address, ClinicRole role) {}
    record InternalGoogleLink(String username, String passwordHash, Long ownerId, String email,
                              String subject, String displayName, ClinicRole role) {}
    record RegistrationResult(boolean approved) {}
    record LegacyShop(String username, String passwordHash) {}

    private static final Logger LOG = LoggerFactory.getLogger(ClinicLogin.class);
    private final LoginAccount shop;
    private final LoginAccount customer;
    private final long customerOwnerId;
    private final Upstream upstream;
    private final ObjectMapper json;
    private final String customersUrl;
    private final String googleClientId;
    private final String publicBaseUrl;
    private final String mailFrom;
    private final String smtpHost;
    private final String smtpUsername;
    private final JavaMailSender mailSender;
    private final GoogleIdTokenVerifier googleVerifier;
    private static final String ACCOUNT_PATH = "/api/internal/clinic-accounts";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private final ReentrantLock registrationLock = new ReentrantLock();

    ClinicLogin(@Value("${clinic.login-username}") String shopUsername,
                @Value("${clinic.login-password-hash}") String shopHash,
                @Value("${clinic.customer-username}") String customerUsername,
                @Value("${clinic.customer-password-hash}") String customerHash,
                @Value("${clinic.customer-owner-id}") long customerOwnerId, Upstream upstream, ObjectMapper json,
                @Value("${clinic.customers-url}") String customersUrl) {
        this(shopUsername, shopHash, customerUsername, customerHash, customerOwnerId, upstream, json, customersUrl,
                "", "http://localhost:8080", "", "", "", null);
    }

    @Autowired
    ClinicLogin(@Value("${clinic.login-username}") String shopUsername,
                @Value("${clinic.login-password-hash}") String shopHash,
                @Value("${clinic.customer-username}") String customerUsername,
                @Value("${clinic.customer-password-hash}") String customerHash,
                @Value("${clinic.customer-owner-id}") long customerOwnerId, Upstream upstream, ObjectMapper json,
                @Value("${clinic.customers-url}") String customersUrl,
                @Value("${clinic.google-client-id:}") String googleClientId,
                @Value("${clinic.public-base-url:http://localhost:8080}") String publicBaseUrl,
                @Value("${clinic.mail-from:}") String mailFrom,
                @Value("${spring.mail.host:}") String smtpHost,
                @Value("${spring.mail.username:}") String smtpUsername,
                JavaMailSender mailSender) {
        shop = new LoginAccount(shopUsername, shopHash);
        customer = new LoginAccount(customerUsername, customerHash);
        if (customer.enabled() && customerOwnerId < 1) throw new IllegalArgumentException("Tài khoản người dùng cần ID chủ nuôi.");
        this.customerOwnerId = customerOwnerId;
        this.upstream = upstream;
        this.json = json;
        this.customersUrl = customersUrl;
        this.googleClientId = googleClientId;
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
        this.mailFrom = mailFrom.isBlank() ? smtpUsername : mailFrom;
        this.smtpHost = smtpHost;
        this.smtpUsername = smtpUsername;
        this.mailSender = mailSender;
        googleVerifier = googleClientId.isBlank() ? null : new GoogleIdTokenVerifier.Builder(
                new NetHttpTransport(), GsonFactory.getDefaultInstance()).setAudience(java.util.List.of(googleClientId)).build();
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClinicSession> login(@RequestBody Credentials credentials, HttpServletRequest request) throws IOException {
        var role = credentials.role() == null ? ClinicRole.SHOP : credentials.role();
        var account = role == ClinicRole.SHOP ? shop : customer;
        String username = credentials.username();
        boolean builtIn = account.isNamed(username);
        var stored = account.verify(credentials, () -> {
            if (builtIn) {
                var existing = findAccount(role, username);
                if (existing != null && role == ClinicRole.SHOP
                        && !WorkspaceContext.MAIN_CLINIC.equals(existing.workspaceKey())) return null;
                return existing == null ? account.configured : existing;
            }
            if (username != null && username.contains("@"))
                return findAccountByEmail(role, username);
            return findAccount(role, username);
        });
        if (builtIn && role == ClinicRole.SHOP && stored == account.configured) {
            var bootstrap = new LegacyShop(account.username.toLowerCase(Locale.ROOT), stored.passwordHash());
            var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/legacy-shop", HttpMethod.POST,
                    MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(bootstrap));
            if (!result.getStatusCode().is2xxSuccessful())
                throw new ApiException(503, "WORKSPACE_UNAVAILABLE", "Khu quản lý shop chưa sẵn sàng.");
            stored = json.readValue(result.getBody(), StoredAccount.class);
        }
        long ownerId = builtIn && role == ClinicRole.CUSTOMER ? customerOwnerId : stored.ownerId() == null ? 0 : stored.ownerId();
        String identityName = builtIn && stored.email() == null ? account.username
                : stored.email() == null ? stored.username() == null ? username : stored.username() : stored.email();
        boolean workspace = role == ClinicRole.SHOP;
        if (workspace && !WorkspaceContext.valid(stored.workspaceKey()))
            throw new ApiException(503, "WORKSPACE_UNAVAILABLE", "Khu quản lý shop chưa sẵn sàng.");
        var session = ClinicSession.start(request, identityName, role,
                workspace || stored.approved(), ownerId,
                workspace ? stored.workspaceKey() : null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RegistrationResult> register(@Valid @RequestBody Registration input) throws JsonProcessingException {
        var account = input.role() == ClinicRole.SHOP ? shop : customer;
        if (account.isNamed(input.username())) throw usernameExists();
        if (!registrationLock.tryLock())
            throw new ApiException(429, "TOO_MANY_ATTEMPTS", "Đang xử lý đăng ký. Vui lòng thử lại.");
        try {
            String email = input.email().strip().toLowerCase(Locale.ROOT);
            String username = input.username() == null ? "email_" + sha256(email) : input.username().toLowerCase(Locale.ROOT);
            var data = new InternalRegistration(username, LoginAccount.hash(input.password()), input.displayName(), email,
                    input.phone(), input.address());
            var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/" + input.role(), HttpMethod.POST,
                    MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(data));
            if (result.getStatusCode().value() == 409) throw usernameExists();
            if (result.getStatusCode().value() != 201) throw ApiException.invalid("Không thể tạo tài khoản với thông tin đã nhập.");
            return ResponseEntity.status(201).body(new RegistrationResult(true));
        } finally {
            registrationLock.unlock();
        }
    }

    @GetMapping("/config")
    ResponseEntity<java.util.Map<String, String>> publicAuthConfig() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(java.util.Map.of("googleClientId", googleClientId));
    }

    @PostMapping(path = "/google", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> google(@Valid @RequestBody GoogleCredentials input, HttpServletRequest request)
            throws IOException {
        if (googleVerifier == null) throw new ApiException(503, "GOOGLE_NOT_CONFIGURED", "Đăng nhập Google chưa được cấu hình.");
        var identity = verifyGoogleCredential(input.credential());
        var profile = identity.getPayload();
        String email = profile.getEmail().strip().toLowerCase(Locale.ROOT);
        Object nameClaim = profile.get("name");
        String displayName = input.displayName() == null || input.displayName().isBlank()
                ? nameClaim instanceof String name ? name : "" : input.displayName().strip();
        var role = input.role() == null ? ClinicRole.CUSTOMER : input.role();
        var data = new InternalGoogleRegistration(profile.getSubject(), email, displayName, input.phone(), input.address(), role);
        var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/google/sign-in", HttpMethod.POST,
                MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(data));
        if (result.getStatusCode().value() == 428)
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .body(new GoogleProfileRequired(email, displayName == null ? "" : displayName));
        if (result.getStatusCode().value() != 200)
            throw new ApiException(result.getStatusCode().value(), "GOOGLE_ACCOUNT_ERROR",
                    "Không thể đăng nhập bằng tài khoản Google này.");
        var account = json.readValue(result.getBody(), StoredAccount.class);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(startGoogleSession(account, role, request));
    }

    @PostMapping(path = "/google/link", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClinicSession> linkGoogle(@Valid @RequestBody GoogleLinkCredentials input,
                                             HttpServletRequest request) throws IOException {
        if (googleVerifier == null) throw new ApiException(503, "GOOGLE_NOT_CONFIGURED", "Đăng nhập Google chưa được cấu hình.");
        var identity = verifyGoogleCredential(input.credential());
        var username = input.username().trim();
        var role = input.role() == null ? ClinicRole.CUSTOMER : input.role();
        var login = role == ClinicRole.SHOP ? shop : customer;
        boolean builtIn = login.isNamed(username);
        var account = login.verify(new Credentials(username, input.password(), role), () -> {
            if (builtIn) {
                var override = findAccount(role, username);
                if (role == ClinicRole.SHOP)
                    return override != null && WorkspaceContext.MAIN_CLINIC.equals(override.workspaceKey()) ? override : null;
                return override == null ? login.configured : override;
            }
            if (username.contains("@")) return findAccountByEmail(role, username);
            return findAccount(role, username);
        });
        long ownerId = builtIn && role == ClinicRole.CUSTOMER ? customerOwnerId : account.ownerId() == null ? 0 : account.ownerId();
        if ((role == ClinicRole.CUSTOMER && ownerId < 1)
                || (role == ClinicRole.SHOP && !WorkspaceContext.valid(account.workspaceKey())))
            throw new ApiException(403, "ACCOUNT_NOT_READY", "Tài khoản chưa sẵn sàng.");
        String accountName = (account.username() == null ? login.username : account.username()).toLowerCase(Locale.ROOT);
        String displayName = account.displayName() == null ? accountName : account.displayName();
        String passwordHash = role == ClinicRole.SHOP ? account.passwordHash() : LoginAccount.hash(input.password());
        var data = new InternalGoogleLink(accountName, passwordHash, role == ClinicRole.SHOP ? null : ownerId,
                identity.getPayload().getEmail().strip().toLowerCase(Locale.ROOT),
                identity.getPayload().getSubject(), displayName, role);
        var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/google/link", HttpMethod.POST,
                MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(data));
        if (result.getStatusCode().value() != 200)
            throw new ApiException(result.getStatusCode().value(), "GOOGLE_ACCOUNT_LINKED",
                    "Không thể liên kết Gmail với tài khoản này.");
        var linkedAccount = json.readValue(result.getBody(), StoredAccount.class);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(startGoogleSession(linkedAccount, role, request));
    }

    @PostMapping(path = "/password-reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PasswordResetChallenge> requestPasswordReset(@Valid @RequestBody PasswordResetRequest input) throws IOException {
        if (smtpHost.isBlank() || mailFrom.isBlank() || mailSender == null)
            throw new ApiException(503, "EMAIL_NOT_CONFIGURED", "Dịch vụ gửi email chưa được cấu hình.");
        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        String code = String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(1_000_000));
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PasswordResetChallenge(token));
        var role = input.role() == null ? ClinicRole.CUSTOMER : input.role();
        var issue = new PasswordResetIssue(input.email().strip().toLowerCase(Locale.ROOT), sha256("otp:" + token),
                role, sha256(token + ":" + code));
        var result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/password-reset/issue", HttpMethod.POST,
                MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(issue));
        if (result.getStatusCode().value() == 404) {
            var alternateRole = role == ClinicRole.SHOP ? ClinicRole.CUSTOMER : ClinicRole.SHOP;
            var alternateIssue = new PasswordResetIssue(issue.email(), issue.tokenHash(), alternateRole, issue.codeHash());
            result = upstream.exchange(customersUrl, ACCOUNT_PATH + "/password-reset/issue", HttpMethod.POST,
                    MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(alternateIssue));
        }
        if (result.getStatusCode().value() == 404 || result.getStatusCode().value() == 429)
            return response;
        if (result.getStatusCode().value() != 200)
            throw new ApiException(503, "RESET_UNAVAILABLE", "Không thể xử lý yêu cầu đặt lại mật khẩu.");
        var target = json.readValue(result.getBody(), PasswordResetTarget.class);
        var mail = new SimpleMailMessage();
        mail.setFrom(mailFrom);
        mail.setTo(target.email());
        mail.setSubject("Đặt lại mật khẩu PetClinic");
        mail.setText("Xin chào " + target.displayName() + ",\n\n"
                + "Mã xác nhận của bạn là: " + code + "\n"
                + "Nhập mã tại trang đặt lại mật khẩu PetClinic. Mã dùng một lần và hết hạn sau 15 phút.\n"
                + publicBaseUrl + "\n\n"
                + "Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.");
        try {
            mailSender.send(mail);
        } catch (MailException error) {
            LOG.error("Password-reset email delivery failed.");
        }
        return response;
    }

    @PostMapping(path = "/password-reset/complete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> completePasswordReset(@Valid @RequestBody PasswordResetCompletion input) throws JsonProcessingException {
        boolean withCode = input.code() != null;
        String tokenHash = sha256(withCode ? "otp:" + input.token() : input.token());
        String codeHash = withCode ? sha256(input.token() + ":" + input.code()) : null;
        var update = new PasswordResetToken(tokenHash, LoginAccount.hash(input.password()), codeHash);
        String path = withCode ? "/password-reset/verify-code" : "/password-reset/complete";
        var result = upstream.exchange(customersUrl, ACCOUNT_PATH + path, HttpMethod.POST,
                MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(update));
        if (result.getStatusCode().value() == 204) return ResponseEntity.noContent().build();
        if (result.getStatusCode().value() == 400 || result.getStatusCode().value() == 404)
            throw ApiException.invalid(withCode ? "Mã xác nhận không đúng, đã hết hạn hoặc đã vượt số lần thử."
                    : "Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn.");
        throw new ApiException(503, "RESET_UNAVAILABLE", "Không thể đặt lại mật khẩu. Vui lòng thử lại sau.");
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

    private StoredAccount findAccountByEmail(ClinicRole role, String email) {
        try {
            String encoded = java.net.URLEncoder.encode(email.strip().toLowerCase(Locale.ROOT), StandardCharsets.UTF_8);
            return upstream.get(customersUrl, ACCOUNT_PATH + "/by-email?role=" + role + "&email=" + encoded, StoredAccount.class);
        } catch (ApiException error) {
            if (error.status == 404) return null;
            throw error;
        }
    }

    private ClinicSession startGoogleSession(StoredAccount account, ClinicRole role, HttpServletRequest request) {
        if (role == ClinicRole.SHOP) {
            if (!WorkspaceContext.valid(account.workspaceKey()))
                throw new ApiException(403, "ACCOUNT_NOT_READY", "Khu quản lý shop chưa sẵn sàng.");
            return ClinicSession.start(request, account.email(), role, true, 0, account.workspaceKey());
        }
        if (account.ownerId() == null || !account.approved())
            throw new ApiException(403, "ACCOUNT_NOT_READY", "Tài khoản chủ nuôi chưa sẵn sàng.");
        return ClinicSession.start(request, account.email(), ClinicRole.CUSTOMER, true, account.ownerId(), null);
    }

    private GoogleIdToken verifyGoogleCredential(String credential) {
        final GoogleIdToken token;
        try {
            token = googleVerifier.verify(credential);
        } catch (IOException error) {
            LOG.error("Google ID token verification could not reach Google's key service.", error);
            throw new ApiException(503, "GOOGLE_UNAVAILABLE", "Không thể xác minh Google lúc này. Vui lòng thử lại.");
        } catch (GeneralSecurityException error) {
            throw new ApiException(401, "INVALID_GOOGLE_CREDENTIAL", "Phiên đăng nhập Google không hợp lệ.");
        }
        if (token == null || !Boolean.TRUE.equals(token.getPayload().getEmailVerified())
                || token.getPayload().getEmail() == null || token.getPayload().getEmail().isBlank())
            throw new ApiException(401, "INVALID_GOOGLE_CREDENTIAL", "Tài khoản Google chưa được xác minh.");
        return token;
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("SHA-256 is unavailable.", error);
        }
    }

    private static boolean validUsername(String username) {
        return username.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{2,79}");
    }

    private static ApiException usernameExists() {
        return new ApiException(409, "ACCOUNT_EXISTS", "Tên đăng nhập hoặc email này đã được sử dụng.");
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
        if (credentials.username() == null || credentials.username().isBlank() || credentials.username().length() > 254
                || credentials.password() == null || credentials.password().isEmpty() || credentials.password().length() > 128) {
            throw ApiException.invalid("Nhập tên đăng nhập và mật khẩu.");
        }
        if (!verification.tryLock()) throw rateLimited();
        try {
            var cutoff = Instant.now().minus(ATTEMPT_WINDOW);
            while (!failures.isEmpty() && !failures.peekFirst().isAfter(cutoff)) failures.removeFirst();
            if (failures.size() >= MAX_FAILURES) throw rateLimited();
            var stored = lookup.get();
            var fields = stored == null || stored.passwordHash() == null ? null : decodeHash(stored.passwordHash());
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
