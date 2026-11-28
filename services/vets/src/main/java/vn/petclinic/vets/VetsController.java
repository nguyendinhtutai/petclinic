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
    record VetView(long id, String name, List<String> specialties, String portrait, String caption) {
        VetView(Vet vet) { this(vet.id, vet.name, vet.specialties.stream().sorted().toList(), vet.portrait, vet.caption); }
    }
    record VetInput(@NotBlank @Size(max = 120) String name,
                    @NotEmpty List<@NotBlank @Size(max = 120) String> specialties,
                    @Size(max = 700000) String portrait, @Size(max = 400) String caption) {}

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
        updateProfile(vet, input);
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
        updateProfile(vet, input);
        return new VetView(vets.saveAndFlush(vet));
    }

    @GetMapping("/{id}")
    VetView find(@PathVariable @Positive long id) {
        return new VetView(vets.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy bác sĩ.")));
    }

    private static void updateProfile(Vet vet, VetInput input) {
        if (input.caption() != null) vet.caption = input.caption().strip();
        if (input.portrait() == null) return;
        if (input.portrait().isEmpty()) {
            vet.portrait = null;
            return;
        }
        String value = input.portrait();
        if (!value.startsWith("data:image/png;base64,") && !value.startsWith("data:image/jpeg;base64,"))
            throw ApiException.invalid("Ảnh bác sĩ phải là PNG hoặc JPEG.");
        try {
            byte[] bytes = java.util.Base64.getDecoder().decode(value.substring(value.indexOf(',') + 1));
            if (bytes.length > 512 * 1024) throw ApiException.invalid("Ảnh bác sĩ tối đa 512 KB.");
            try (var stream = new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
                var readers = javax.imageio.ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) throw ApiException.invalid("Ảnh bác sĩ không hợp lệ.");
                var reader = readers.next();
                try {
                    reader.setInput(stream);
                    String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                    if (!java.util.Set.of("png", "jpeg").contains(format)
                            || !value.startsWith("data:image/" + format + ";")
                            || reader.getWidth(0) > 1600 || reader.getHeight(0) > 1600)
                        throw ApiException.invalid("Ảnh bác sĩ tối đa 1600 × 1600 px và đúng định dạng.");
                    reader.read(0);
                    vet.portrait = value;
                } finally {
                    reader.dispose();
                }
            }
        } catch (java.io.IOException | IllegalArgumentException error) {
            throw ApiException.invalid("Không đọc được ảnh bác sĩ.");
        }
    }

    private static Set<String> specialties(List<String> values) {
        var result = new LinkedHashSet<String>();
        values.stream().map(String::strip).forEach(result::add);
        return result;
    }
}
