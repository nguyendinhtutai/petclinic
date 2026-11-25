package vn.petclinic.vets;

import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VetsTest {
    @Test
    void returnsSpecialtiesAndReportsMissingVet() {
        var repository = mock(VetRepository.class);
        var vet = new Vet();
        vet.id = 1L;
        vet.name = "Vũ Mai";
        vet.specialties = Set.of("Nội khoa");
        when(repository.findById(1L)).thenReturn(Optional.of(vet));
        var controller = new VetsController(repository);
        assertThat(controller.find(1).specialties()).containsExactly("Nội khoa");
        assertThatThrownBy(() -> controller.find(9)).isInstanceOf(ApiException.class)
                .hasMessage("Không tìm thấy bác sĩ.");
    }
}
