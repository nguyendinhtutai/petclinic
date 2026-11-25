package vn.petclinic.customers;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PetCodeTest {
    @Test
    void formatsSequenceWithLeadingZeros() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT nextval('pet_code_seq')", Long.class)).thenReturn(42L);
        assertThat(new PetCodeService(jdbc).nextCode()).isEqualTo("PET-000042");
    }
}
