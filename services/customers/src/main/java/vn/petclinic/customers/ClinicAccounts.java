package vn.petclinic.customers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/internal/clinic-accounts")
class ClinicAccounts {
    enum Role { CUSTOMER, SHOP }
    record Registration(@Pattern(regexp = "[a-z0-9][a-z0-9._-]{2,79}") @NotBlank String username,
                        @NotBlank @Size(max = 120) String passwordHash,
                        @NotBlank @Size(max = 120) String displayName,
                        @Size(max = 32) String phone, @Size(max = 240) String address) {}
    record Account(String passwordHash, Long ownerId, boolean approved) {}
    record Shop(String username, String displayName) {}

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
            if (input.phone() == null || input.phone().isBlank() || input.address() == null || input.address().isBlank())
                throw ApiException.invalid("Nhập số điện thoại và địa chỉ.");
            ownerId = database.queryForObject("INSERT INTO owners (name, phone, address) VALUES (?, ?, ?) RETURNING id",
                    Long.class, input.displayName().strip(), input.phone().strip(), input.address().strip());
        }
        try {
            database.update("""
                INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved)
                VALUES (?, ?, ?, ?, ?, ?)
                """, role.name(), input.username(), input.passwordHash(), input.displayName().strip(), ownerId,
                    role == Role.CUSTOMER);
        } catch (DuplicateKeyException error) {
            throw new ApiException(409, "USERNAME_EXISTS", "Tên đăng nhập này đã được sử dụng.");
        }
    }

    @GetMapping("/{role}/{username}")
    Account find(@PathVariable Role role, @PathVariable String username) {
        return database.query("""
                SELECT password_hash, owner_id, approved FROM clinic_accounts WHERE role = ? AND username = ?
                """, (row, index) -> new Account(row.getString(1), row.getObject(2, Long.class), row.getBoolean(3)),
                role.name(), username).stream().findFirst().orElseThrow(() -> ApiException.missing("Không tìm thấy tài khoản."));
    }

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
}
