package vn.petclinic.vets;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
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
    record VetInput(@NotBlank @Size(max = 120) String name,
                    @NotEmpty List<@NotBlank @Size(max = 120) String> specialties) {}

    private final VetRepository vets;

    VetsController(VetRepository vets) {
        this.vets = vets;
    }

    @GetMapping
    List<VetView> list() {
        return vets.findAll(Sort.by("id")).stream().map(VetView::new).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    VetView create(@Valid @RequestBody VetInput input) {
        var vet = new Vet();
        vet.name = input.name().strip();
        vet.specialties = specialties(input.specialties());
        return new VetView(vets.saveAndFlush(vet));
    }

    @PutMapping("/{id}")
    @Transactional
    VetView update(@PathVariable @Positive long id, @Valid @RequestBody VetInput input) {
        var vet = vets.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy bác sĩ."));
        vet.name = input.name().strip();
        if (vet.specialties == null) vet.specialties = new LinkedHashSet<>();
        else vet.specialties.clear();
        vet.specialties.addAll(specialties(input.specialties()));
        return new VetView(vets.saveAndFlush(vet));
    }

    @GetMapping("/{id}")
    VetView find(@PathVariable @Positive long id) {
        return new VetView(vets.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy bác sĩ.")));
    }

    private static Set<String> specialties(List<String> values) {
        var result = new LinkedHashSet<String>();
        values.stream().map(String::strip).forEach(result::add);
        return result;
    }
}
