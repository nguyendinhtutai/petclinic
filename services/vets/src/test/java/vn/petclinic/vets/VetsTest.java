package vn.petclinic.vets;

import java.util.Optional;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VetsTest {
    @Test
    void createsVetWithTrimmedNameAndSpecialties() {
        var repository = mock(VetRepository.class);
        when(repository.saveAndFlush(any(Vet.class))).thenAnswer(invocation -> {
            var vet = invocation.<Vet>getArgument(0);
            vet.id = 5L;
            return vet;
        });

        var result = new VetsController(repository).create(
                new VetsController.VetInput("  An Nguyễn  ", List.of(" Nội khoa ", "Da liễu"), null, "Giờ khám theo lịch"));

        assertThat(result.id()).isEqualTo(5L);
        assertThat(result.caption()).isEqualTo("Giờ khám theo lịch");
        assertThat(result.name()).isEqualTo("An Nguyễn");
        assertThat(result.specialties()).containsExactly("Da liễu", "Nội khoa");
    }

    @Test
    void updatesVetAndReportsMissingVet() {
        var repository = mock(VetRepository.class);
        var vet = new Vet();
        vet.id = 1L;
        vet.name = "Vũ Mai";
        vet.specialties = new java.util.LinkedHashSet<>(Set.of("Nội khoa"));
        when(repository.findById(1L)).thenReturn(Optional.of(vet));
        when(repository.saveAndFlush(vet)).thenReturn(vet);
        var controller = new VetsController(repository);

        var result = controller.update(1L, new VetsController.VetInput("  Vũ Mai  ", List.of("Da liễu"), null, null));

        assertThat(result.name()).isEqualTo("Vũ Mai");
        assertThat(result.specialties()).containsExactly("Da liễu");
        when(repository.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.update(9L,
                new VetsController.VetInput("Missing", List.of("Nội khoa"), null, null)))
                .isInstanceOf(ApiException.class).hasMessage("Không tìm thấy bác sĩ.");
    }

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
