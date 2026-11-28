package vn.petclinic.visits;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

interface VisitRepository extends JpaRepository<Visit, Long> {
    List<Visit> findByPetIdOrderByVisitDateDescIdDesc(long petId);
    java.util.Optional<Visit> findByAppointmentId(long appointmentId);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            INSERT INTO visits (pet_id, visit_date, description, appointment_id)
            VALUES (:petId, :date, :description, :appointmentId)
            ON CONFLICT (appointment_id) DO NOTHING
            """, nativeQuery = true)
    void saveForAppointment(long petId, LocalDate date, String description, long appointmentId);
}

@RestController
@RequestMapping("/api/visits")
class VisitsController {
    record VisitInput(@NotNull @Positive Long petId, @NotNull @PastOrPresent LocalDate visitDate,
                      @NotBlank @Size(max = 1000) String description) {}
    record Notes(@NotBlank @Size(max = 1000) String description) {}
    record VisitView(long id, long petId, LocalDate visitDate, String description) {
        VisitView(Visit visit) { this(visit.id, visit.petId, visit.visitDate, visit.description); }
    }

    private final VisitRepository visits;
    private final Upstream upstream;
    private final String customers;

    VisitsController(VisitRepository visits, Upstream upstream, @Value("${clinic.customers-url}") String customers) {
        this.visits = visits;
        this.upstream = upstream;
        this.customers = customers;
    }

    @GetMapping
    List<VisitView> history(@RequestParam @Positive long petId) {
        return visits.findByPetIdOrderByVisitDateDescIdDesc(petId).stream().map(VisitView::new).toList();
    }

    @GetMapping("/{id}")
    VisitView find(@PathVariable @Positive long id) {
        return new VisitView(visits.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy lượt khám.")));
    }

    @PutMapping("/internal/for-appointment/{appointmentId}")
    @org.springframework.transaction.annotation.Transactional
    VisitView saveForAppointment(@PathVariable @Positive long appointmentId, @Valid @RequestBody VisitInput input) {
        visits.saveForAppointment(input.petId(), input.visitDate(), input.description().strip(), appointmentId);
        return new VisitView(visits.findByAppointmentId(appointmentId).orElseThrow());
    }

    @PatchMapping("/{id}")
    @org.springframework.transaction.annotation.Transactional
    VisitView updateNotes(@PathVariable @Positive long id, @Valid @RequestBody Notes input) {
        var visit = visits.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy lượt khám."));
        visit.description = input.description().strip();
        return new VisitView(visit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    VisitView create(@Valid @RequestBody VisitInput input) {
        upstream.get(customers, "/api/pets/id/" + input.petId(), JsonNode.class);
        var visit = new Visit();
        visit.petId = input.petId();
        visit.visitDate = input.visitDate();
        visit.description = input.description().strip();
        return new VisitView(visits.save(visit));
    }
}
