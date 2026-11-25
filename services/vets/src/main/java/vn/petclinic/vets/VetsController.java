package vn.petclinic.vets;

import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

interface VetRepository extends JpaRepository<Vet, Long> {}

@RestController
@RequestMapping("/api/vets")
@Transactional(readOnly = true)
class VetsController {
    record VetView(long id, String name, List<String> specialties) {
        VetView(Vet vet) { this(vet.id, vet.name, vet.specialties.stream().sorted().toList()); }
    }

    private final VetRepository vets;

    VetsController(VetRepository vets) {
        this.vets = vets;
    }

    @GetMapping
    List<VetView> list() {
        return vets.findAll(Sort.by("id")).stream().map(VetView::new).toList();
    }

    @GetMapping("/{id}")
    VetView find(@PathVariable @Positive long id) {
        return new VetView(vets.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy bác sĩ.")));
    }
}
