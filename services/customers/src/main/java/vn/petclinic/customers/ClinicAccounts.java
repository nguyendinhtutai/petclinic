package vn.petclinic.customers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/internal/clinic-accounts")
class ClinicAccounts {
    enum Role { CUSTOMER, SHOP }
    record Registration(@Pattern(regexp = "[a-z0-9][a-z0-9._-]{2,79}") @NotBlank String username,
                        @Size(max = 120) String passwordHash,
                        @NotBlank @Size(max = 120) String displayName,
                        @NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 32) String phone, @Size(max = 240) String address) {}
    record LegacyShop(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9._-]{2,79}") String username,
                      @NotBlank @Size(max = 120) String passwordHash) {}
    record GoogleRegistration(@NotBlank @Size(max = 255) String subject,
                              @NotBlank @Email @Size(max = 254) String email,
                              @Size(max = 120) String displayName,
                              @Size(max = 32) String phone,
                              @Size(max = 240) String address, Role role) {}
    record GoogleLink(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9._-]{2,79}") String username,
                      @NotBlank @Size(max = 120) String passwordHash, @jakarta.validation.constraints.Positive Long ownerId,
                      @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 255) String subject,
                      @NotBlank @Size(max = 120) String displayName, Role role) {}
    record Account(String passwordHash, Long ownerId, boolean approved, String username, String email,
                   String displayName, String googleSubject, String phone, String workspaceKey) {}
    record ResetIssue(@NotBlank @Email @Size(max = 254) String email,
                      @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String tokenHash, Role role,
                      @Pattern(regexp = "[a-f0-9]{64}") String codeHash) {}
    record ResetTarget(String email, String displayName) {}
    record ResetCompletion(@NotBlank @Pattern(regexp = "[a-f0-9]{64}") String tokenHash,
                           @NotBlank @Size(max = 120) String passwordHash,
                           @Pattern(regexp = "[a-f0-9]{64}") String codeHash) {}

    private final JdbcTemplate database;

    ClinicAccounts(JdbcTemplate database) {
        this.database = database;
    }

    @PostMapping("/{role}")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    void register(@PathVariable Role role, @Valid @RequestBody Registration input) {
        Long ownerId = null;
        if (input.passwordHash() == null || input.passwordHash().isBlank())
            throw ApiException.invalid("Nhập mật khẩu.");
        if (role == Role.CUSTOMER) {
            ownerId = database.queryForObject("INSERT INTO owners (name, phone, address) VALUES (?, ?, ?) RETURNING id",
                    Long.class, input.displayName().strip(), input.phone().strip(),
                    input.address() == null ? "" : input.address().strip());
        }
        try {
            database.update("""
                INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved, email, phone, workspace_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, role.name(), input.username(), input.passwordHash(), input.displayName().strip(), ownerId,
                    role == Role.CUSTOMER, normalizedEmail(input.email()), input.phone().strip(),
                    role == Role.SHOP ? java.util.UUID.randomUUID().toString().replace("-", "") : null);
        } catch (DuplicateKeyException error) {
            throw new ApiException(409, "ACCOUNT_EXISTS", "Tên đăng nhập hoặc email này đã được sử dụng.");
        }
    }

    @PostMapping("/legacy-shop")
    @Transactional
    Account registerLegacyShop(@Valid @RequestBody LegacyShop input) {
        if (WorkspaceContext.current() != null) throw ApiException.missing("Không tìm thấy đường dẫn.");
        database.update("""
                INSERT INTO public.clinic_accounts (role, username, password_hash, display_name, approved, workspace_key)
                VALUES ('SHOP', ?, ?, 'Phòng khám chính', false, ?)
                ON CONFLICT DO NOTHING
                """, input.username(), input.passwordHash(), WorkspaceContext.MAIN_CLINIC);
        var account = find(Role.SHOP, input.username());
        if (!WorkspaceContext.MAIN_CLINIC.equals(account.workspaceKey()))
            throw new ApiException(409, "ACCOUNT_EXISTS", "Tên đăng nhập đã thuộc về một shop khác.");
        return account;
    }

    @GetMapping("/{role}/{username}")
    Account find(@PathVariable Role role, @PathVariable String username) {
        return database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                FROM clinic_accounts WHERE role = ? AND username = ?
                """, ClinicAccounts::account,
                role.name(), username).stream().findFirst().orElseThrow(() -> ApiException.missing("Không tìm thấy tài khoản."));
    }

    @GetMapping("/workspaces/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void workspaceExists(@PathVariable String key) {
        if (!WorkspaceContext.valid(key) || !Boolean.TRUE.equals(database.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM public.clinic_accounts WHERE role = 'SHOP' AND workspace_key = ?)
                """, Boolean.class, key)))
            throw ApiException.missing("Không tìm thấy shop.");
    }

    @PostMapping("/google/sign-in")
    @Transactional
    Account google(@Valid @RequestBody GoogleRegistration input) {
        if (input.role() == Role.SHOP) {
            return database.query("""
                    SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                    FROM clinic_accounts WHERE role = 'SHOP' AND google_subject = ? AND workspace_key IS NOT NULL
                    """, ClinicAccounts::account, input.subject()).stream().findFirst()
                    .orElseThrow(() -> new ApiException(428, "PROFILE_REQUIRED", "Cần liên kết tài khoản shop."));
        }
        String email = normalizedEmail(input.email());
        var existing = database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                FROM clinic_accounts WHERE role = 'CUSTOMER'
                    AND google_subject = ?
                """, ClinicAccounts::account, input.subject()).stream().findFirst();
        if (existing.isEmpty()) {
            existing = database.query("""
                    SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                    FROM clinic_accounts WHERE role = 'CUSTOMER' AND lower(email) = ?
                    """, ClinicAccounts::account, email).stream().findFirst();
        }
        if (existing.isPresent()) {
            var account = existing.get();
            if (account.googleSubject() != null && !account.googleSubject().equals(input.subject()))
                throw new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Email này đã liên kết với một tài khoản Google khác.");
            if (account.googleSubject() == null) {
                database.update("UPDATE clinic_accounts SET google_subject = ? WHERE role = 'CUSTOMER' AND username = ?",
                        input.subject(), account.username());
            }
            return new Account(account.passwordHash(), account.ownerId(), account.approved(), account.username(),
                    account.email(), account.displayName(), input.subject(), account.phone(), null);
        }

        if (input.displayName() == null || input.displayName().isBlank()
                || input.phone() == null || input.phone().isBlank()
                || input.address() == null || input.address().isBlank())
            throw new ApiException(428, "PROFILE_REQUIRED", "Cần bổ sung thông tin chủ nuôi.");
        Long ownerId = database.queryForObject("INSERT INTO owners (name, phone, address) VALUES (?, ?, ?) RETURNING id",
                Long.class, input.displayName().strip(), input.phone().strip(), input.address().strip());
        String username = googleUsername(input.subject());
        try {
            database.update("""
                INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved, email, google_subject)
                VALUES ('CUSTOMER', ?, NULL, ?, ?, true, ?, ?)
                """, username, input.displayName().strip(), ownerId, email, input.subject());
        } catch (DuplicateKeyException error) {
            throw new ApiException(409, "ACCOUNT_EXISTS", "Tài khoản Google đã được liên kết.");
        }
        return new Account(null, ownerId, true, username, email, input.displayName().strip(), input.subject(), null, null);
    }

    @PostMapping("/google/link")
    @Transactional
    Account linkGoogle(@Valid @RequestBody GoogleLink input) {
        String email = normalizedEmail(input.email());
        if (input.role() == Role.SHOP) return linkShopGoogle(input, email);
        if (input.ownerId() == null) throw ApiException.invalid("Thiếu mã chủ nuôi.");
        var existing = database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                FROM clinic_accounts WHERE role = 'CUSTOMER' AND username = ?
                """, ClinicAccounts::account, input.username()).stream().findFirst();
        if (existing.isPresent()) {
            var account = existing.get();
            if (!java.util.Objects.equals(account.ownerId(), input.ownerId())
                    || (account.email() != null && !account.email().equals(email))
                    || (account.googleSubject() != null && !account.googleSubject().equals(input.subject())))
                throw new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Không thể liên kết Gmail với tài khoản này.");
            try {
                database.update("""
                        UPDATE clinic_accounts SET email = ?, google_subject = ?
                        WHERE role = 'CUSTOMER' AND username = ?
                        """, email, input.subject(), input.username());
            } catch (DuplicateKeyException error) {
                throw new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Gmail đã được liên kết với tài khoản khác.");
            }
        } else {
            try {
                database.update("""
                    INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved, email, google_subject)
                    VALUES ('CUSTOMER', ?, ?, ?, ?, true, ?, ?)
                    """, input.username(), input.passwordHash(), input.displayName().strip(), input.ownerId(), email, input.subject());
            } catch (DuplicateKeyException error) {
                throw new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Gmail đã được liên kết với tài khoản khác.");
            }
        }
        return database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                FROM clinic_accounts WHERE role = 'CUSTOMER' AND username = ?
                """, ClinicAccounts::account, input.username()).get(0);
    }

    private Account linkShopGoogle(GoogleLink input, String email) {
        try {
            return database.query("""
                    UPDATE clinic_accounts SET email = ?, google_subject = ?
                    WHERE role = 'SHOP' AND username = ? AND password_hash = ? AND workspace_key IS NOT NULL
                        AND (email IS NULL OR lower(email) = ?)
                        AND (google_subject IS NULL OR google_subject = ?)
                    RETURNING password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key
                    """, ClinicAccounts::account, email, input.subject(), input.username(), input.passwordHash(),
                    email, input.subject()).stream().findFirst()
                    .orElseThrow(() -> new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Hãy dùng email đăng ký của shop."));
        } catch (DuplicateKeyException error) {
            throw new ApiException(409, "GOOGLE_ACCOUNT_LINKED", "Gmail đã được liên kết với tài khoản khác.");
        }
    }

    @GetMapping("/by-email")
    Account findByEmail(@RequestParam(defaultValue = "CUSTOMER") Role role, @RequestParam @Email @Size(max = 254) String email) {
        return database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject, phone, workspace_key FROM clinic_accounts WHERE role = ? AND lower(email) = ?
                """, ClinicAccounts::account, role.name(), normalizedEmail(email)).stream().findFirst()
                .orElseThrow(() -> ApiException.missing("Không tìm thấy tài khoản."));
    }

    @PostMapping("/password-reset/issue")
    @Transactional
    ResponseEntity<ResetTarget> issuePasswordReset(@Valid @RequestBody ResetIssue input) {
        String email = normalizedEmail(input.email());
        String role = input.role() == Role.SHOP ? "SHOP" : "CUSTOMER";
        var account = database.query("""
                SELECT username, display_name FROM clinic_accounts
                WHERE role = ? AND lower(email) = ? AND (role <> 'SHOP' OR workspace_key IS NOT NULL)
                FOR UPDATE
                """, (row, index) -> new String[]{row.getString(1), row.getString(2)}, role, email)
                .stream().findFirst();
        if (account.isEmpty()) return ResponseEntity.notFound().build();

        var target = account.get();
        Integer recent = database.queryForObject("""
                SELECT count(*) FROM clinic_password_reset_tokens
                WHERE role = ? AND username = ? AND created_at > now() - interval '1 hour'
                """, Integer.class, role, target[0]);
        if (recent != null && recent >= 3) throw new ApiException(429, "RESET_RATE_LIMIT", "Vui lòng thử lại sau.");
        database.update("""
                INSERT INTO clinic_password_reset_tokens (token_hash, role, username, expires_at, code_hash)
                VALUES (?, ?, ?, ?, ?)
                """, input.tokenHash(), role, target[0], OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(15), input.codeHash());
        return ResponseEntity.ok(new ResetTarget(email, target[1]));
    }

    @PostMapping("/password-reset/complete")
    @Transactional
    ResponseEntity<Void> completePasswordReset(@Valid @RequestBody ResetCompletion input) {
        return redeemPasswordReset(input.tokenHash(), input.passwordHash(), null);
    }

    @PostMapping("/password-reset/verify-code")
    @Transactional
    ResponseEntity<Void> verifyPasswordResetCode(@Valid @RequestBody ResetCompletion input) {
        if (input.codeHash() == null) return ResponseEntity.badRequest().build();
        return redeemPasswordReset(input.tokenHash(), input.passwordHash(), input.codeHash());
    }

    private ResponseEntity<Void> redeemPasswordReset(String tokenHash, String passwordHash, String codeHash) {
        var account = database.query("""
                SELECT a.role, a.username FROM clinic_accounts a JOIN clinic_password_reset_tokens t
                    ON a.role = t.role AND a.username = t.username
                WHERE t.token_hash = ? AND t.expires_at > now() AND t.used_at IS NULL
                FOR UPDATE OF a
                """, (row, index) -> new String[]{row.getString(1), row.getString(2)}, tokenHash).stream().findFirst();
        if (account.isEmpty()) return ResponseEntity.badRequest().build();
        int redeemed = database.update("""
                UPDATE clinic_password_reset_tokens SET used_at = now()
                WHERE token_hash = ? AND expires_at > now() AND used_at IS NULL AND failed_attempts < 5
                    AND code_hash IS NOT DISTINCT FROM CAST(? AS varchar)
                """, tokenHash, codeHash);
        if (redeemed != 1) {
            if (codeHash != null) database.update("""
                    UPDATE clinic_password_reset_tokens SET failed_attempts = failed_attempts + 1
                    WHERE token_hash = ? AND expires_at > now() AND used_at IS NULL
                        AND code_hash IS NOT NULL AND failed_attempts < 5
                    """, tokenHash);
            return ResponseEntity.badRequest().build();
        }
        String[] target = account.get();
        database.update("UPDATE clinic_accounts SET password_hash = ? WHERE role = ? AND username = ?",
                passwordHash, target[0], target[1]);
        database.update("""
                UPDATE clinic_password_reset_tokens SET used_at = now()
                WHERE role = ? AND username = ? AND used_at IS NULL
                """, target[0], target[1]);
        return ResponseEntity.noContent().build();
    }

    private static Account account(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Account(row.getString("password_hash"), row.getObject("owner_id", Long.class),
                row.getBoolean("approved"), row.getString("username"), row.getString("email"),
                row.getString("display_name"), row.getString("google_subject"), row.getString("phone"), row.getString("workspace_key"));
    }

    private static String normalizedEmail(String email) {
        return email == null ? null : email.strip().toLowerCase(java.util.Locale.ROOT);
    }

    private static String googleUsername(String subject) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return "google_" + java.util.HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable.", error);
        }
    }
}
