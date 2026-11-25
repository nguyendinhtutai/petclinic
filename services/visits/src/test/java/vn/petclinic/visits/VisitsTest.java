package vn.petclinic.visits;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class VisitsTest {
    @Test
    void neverSavesVisitForMissingPet() {
        var upstream = mock(Upstream.class);
        var visits = mock(VisitRepository.class);
        when(upstream.get("http://customers", "/api/pets/id/99", JsonNode.class))
                .thenThrow(ApiException.missing("Không tìm thấy thú cưng."));
        var controller = new VisitsController(visits, upstream, "http://customers");
        assertThatThrownBy(() -> controller.create(new VisitsController.VisitInput(99L,
                LocalDate.of(2024, 6, 1), "Khám định kỳ"))).isInstanceOf(ApiException.class);
        verifyNoInteractions(visits);
    }
}
