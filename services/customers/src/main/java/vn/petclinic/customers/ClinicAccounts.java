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
import java.util.List;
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
                        @Email @Size(max = 254) String email,
                        @Size(max = 32) String phone, @Size(max = 240) String address) {}
    record GoogleRegistration(@NotBlank @Size(max = 255) String subject,
                              @NotBlank @Email @Size(max = 254) String email,
                              @Size(max = 120) String displayName,
                              @Size(max = 32) String phone,
                              @Size(max = 240) String address) {}
    record GoogleLink(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9._-]{2,79}") String username,
                      @NotBlank @Size(max = 120) String passwordHash, @jakarta.validation.constraints.Positive long ownerId,
                      @NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 255) String subject,
                      @NotBlank @Size(max = 120) String displayName) {}
    record Account(String passwordHash, Long ownerId, boolean approved, String username, String email,
                   String displayName, String googleSubject) {}
    record ResetIssue(@NotBlank @Email @Size(max = 254) String email,
                      @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String tokenHash) {}
    record ResetTarget(String email, String displayName) {}
    record ResetCompletion(@NotBlank @Pattern(regexp = "[a-f0-9]{64}") String tokenHash,
                           @NotBlank @Size(max = 120) String passwordHash) {}

    private final JdbcTemplate database;

    ClinicAccounts(JdbcTemplate database) {
        this.database = database;
    }

    @PostMapping("/{role}")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    void register(@PathVariable Role role, @Valid @RequestBody Registration input) {
        Long ownerId = null;
        if (role == Role.CUSTOMER) {
            if (input.email() == null || input.email().isBlank()
                    || input.phone() == null || input.phone().isBlank()
                    || input.address() == null || input.address().isBlank()
                    || input.passwordHash() == null || input.passwordHash().isBlank())
                throw ApiException.invalid("Nhập email, mật khẩu, số điện thoại và địa chỉ.");
            ownerId = database.queryForObject("INSERT INTO owners (name, phone, address) VALUES (?, ?, ?) RETURNING id",
                    Long.class, input.displayName().strip(), input.phone().strip(), input.address().strip());
        } else if (input.passwordHash() == null || input.passwordHash().isBlank()) {
            throw ApiException.invalid("Nhập mật khẩu.");
        }
        try {
            database.update("""
                INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved, email)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, role.name(), input.username(), input.passwordHash(), input.displayName().strip(), ownerId,
                    role == Role.CUSTOMER, normalizedEmail(input.email()));
        } catch (DuplicateKeyException error) {
            throw new ApiException(409, "ACCOUNT_EXISTS", "Tên đăng nhập hoặc email này đã được sử dụng.");
        }
    }

    record Shop(String username, String displayName) {}

    @GetMapping("/pending-shops")
    List<Shop> pending() {
        return database.query("""
                SELECT username, display_name FROM clinic_accounts WHERE role = 'SHOP' AND NOT approved ORDER BY username
                """, (row, index) -> new Shop(row.getString(1), row.getString(2)));
    }

    @PostMapping("/pending-shops/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void approve(@PathVariable String username) {
        if (database.update("UPDATE clinic_accounts SET approved = true WHERE role = 'SHOP' AND username = ?", username) == 0)
            throw ApiException.missing("Không tìm thấy đăng ký shop.");
    }

    @GetMapping("/{role}/{username}")
    Account find(@PathVariable Role role, @PathVariable String username) {
        return database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
                FROM clinic_accounts WHERE role = ? AND username = ?
                """, ClinicAccounts::account,
                role.name(), username).stream().findFirst().orElseThrow(() -> ApiException.missing("Không tìm thấy tài khoản."));
    }

    @PostMapping("/google/sign-in")
    @Transactional
    Account google(@Valid @RequestBody GoogleRegistration input) {
        String email = normalizedEmail(input.email());
        var existing = database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
                FROM clinic_accounts WHERE role = 'CUSTOMER'
                    AND google_subject = ?
                """, ClinicAccounts::account, input.subject()).stream().findFirst();
        if (existing.isEmpty()) {
            existing = database.query("""
                    SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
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
                    account.email(), account.displayName(), input.subject());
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
        return new Account(null, ownerId, true, username, email, input.displayName().strip(), input.subject());
    }

    @PostMapping("/google/link")
    @Transactional
    Account linkGoogle(@Valid @RequestBody GoogleLink input) {
        String email = normalizedEmail(input.email());
        var existing = database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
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
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
                FROM clinic_accounts WHERE role = 'CUSTOMER' AND username = ?
                """, ClinicAccounts::account, input.username()).get(0);
    }

    @GetMapping("/by-email")
    Account findByEmail(@RequestParam @Email @Size(max = 254) String email) {
        return database.query("""
                SELECT password_hash, owner_id, approved, username, email, display_name, google_subject
                FROM clinic_accounts WHERE role = 'CUSTOMER' AND lower(email) = ?
                """, ClinicAccounts::account, normalizedEmail(email)).stream().findFirst()
                .orElseThrow(() -> ApiException.missing("Không tìm thấy tài khoản."));
    }

    @PostMapping("/password-reset/issue")
    @Transactional
    ResponseEntity<ResetTarget> issuePasswordReset(@Valid @RequestBody ResetIssue input) {
        String email = normalizedEmail(input.email());
        var account = database.query("""
                SELECT username, display_name FROM clinic_accounts
                WHERE role = 'CUSTOMER' AND lower(email) = ?
                """, (row, index) -> new String[]{row.getString(1), row.getString(2)}, email)
                .stream().findFirst();
        if (account.isEmpty()) return ResponseEntity.notFound().build();

        var target = account.get();
        Integer recent = database.queryForObject("""
                SELECT count(*) FROM clinic_password_reset_tokens
                WHERE role = 'CUSTOMER' AND username = ? AND created_at > now() - interval '1 hour'
                """, Integer.class, target[0]);
        if (recent != null && recent >= 3) throw new ApiException(429, "RESET_RATE_LIMIT", "Vui lòng thử lại sau.");
        database.update("""
                INSERT INTO clinic_password_reset_tokens (token_hash, role, username, expires_at)
                VALUES (?, 'CUSTOMER', ?, ?)
                """, input.tokenHash(), target[0], OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(15));
        return ResponseEntity.ok(new ResetTarget(email, target[1]));
    }

    @PostMapping("/password-reset/complete")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void completePasswordReset(@Valid @RequestBody ResetCompletion input) {
        var username = database.query("""
                SELECT username FROM clinic_password_reset_tokens
                WHERE token_hash = ? AND role = 'CUSTOMER' AND expires_at > now() AND used_at IS NULL
                FOR UPDATE
                """, (row, index) -> row.getString(1), input.tokenHash()).stream().findFirst()
                .orElseThrow(() -> ApiException.invalid("Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn."));
        database.update("UPDATE clinic_accounts SET password_hash = ? WHERE role = 'CUSTOMER' AND username = ?",
                input.passwordHash(), username);
        database.update("""
                UPDATE clinic_password_reset_tokens SET used_at = now()
                WHERE role = 'CUSTOMER' AND username = ? AND used_at IS NULL
                """, username);
    }

    private static Account account(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Account(row.getString("password_hash"), row.getObject("owner_id", Long.class),
                row.getBoolean("approved"), row.getString("username"), row.getString("email"),
                row.getString("display_name"), row.getString("google_subject"));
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
