package vn.petclinic.customers;

import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class PetCodeService {
    private final JdbcTemplate jdbc;

    PetCodeService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    String nextCode() {
        Long sequence = jdbc.queryForObject("SELECT nextval('pet_code_seq')", Long.class);
        return String.format(Locale.ROOT, "PET-%06d", sequence);
    }
}
