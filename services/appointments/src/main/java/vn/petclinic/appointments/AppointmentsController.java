package vn.petclinic.appointments;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/appointments")
class AppointmentsController {
    private static final ZoneOffset CLINIC_ZONE = ZoneOffset.ofHours(7);
    private static final LocalTime OPEN = LocalTime.of(8, 0);
    private static final LocalTime CLOSE = LocalTime.of(17, 0);
    private static final int SLOT_MINUTES = 30;

    record Booking(@NotNull @Positive Long petId, @NotNull @Positive Long vetId,
                   @NotNull OffsetDateTime startTime, @Valid BookingDetails details) {}
    record BookingDetails(@NotBlank @Size(max = 120) String ownerName,
                          @NotBlank @Size(max = 32) @Pattern(regexp = "[+0-9() .-]+") String contactPhone,
                          @NotBlank @Size(max = 120) String petBreed,
                          @NotBlank @Size(max = 120) String specialty,
                          @NotBlank @Size(max = 1000) String petCondition) {}
    record VisitInput(long petId, LocalDate visitDate, String description) {}
    record SavedVisit(long id) {}
    record StatusChange(@NotNull Appointment.Status status) {}
    record Slot(OffsetDateTime startTime, OffsetDateTime endTime, boolean available) {}
    record View(long id, long petId, long vetId, OffsetDateTime startTime,
                OffsetDateTime endTime, Appointment.Status status, BookingDetails details, Long visitId) {
        View(Appointment value) { this(value, null); }
        View(Appointment value, Long visitId) {
            this(value.id, value.petId, value.vetId, value.startTime.withOffsetSameInstant(CLINIC_ZONE),
                    value.endTime.withOffsetSameInstant(CLINIC_ZONE), value.status,
                    value.ownerName == null ? null : new BookingDetails(value.ownerName, value.contactPhone,
                            value.petBreed, value.specialty, value.petCondition), visitId);
        }
    }

    private final AppointmentRepository appointments;
    private final Upstream upstream;
    private final String customers;
    private final String vets;
    private final String visits;

    AppointmentsController(AppointmentRepository appointments, Upstream upstream,
                           @Value("${clinic.customers-url}") String customers,
                           @Value("${clinic.vets-url}") String vets,
                           @Value("${clinic.visits-url}") String visits) {
        this.appointments = appointments;
        this.upstream = upstream;
        this.customers = customers;
        this.vets = vets;
        this.visits = visits;
    }

    @GetMapping
    List<View> list(@RequestParam(required = false) @Positive Long petId,
                    @RequestParam(required = false) @Positive Long vetId,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                    @RequestParam(required = false) Appointment.Status status) {
        var start = date == null ? null : date.atStartOfDay().atOffset(CLINIC_ZONE);
        var end = start == null ? null : start.plusDays(1);
        return appointments.matching(petId, vetId, start, end, date == null, status).stream().map(View::new).toList();
    }

    @GetMapping("/available")
    List<Slot> available(@RequestParam @Positive long vetId, @RequestParam(required = false) @Positive Long petId,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        var start = date.atTime(OPEN).atOffset(CLINIC_ZONE);
        var end = date.atTime(CLOSE).atOffset(CLINIC_ZONE);
        var bookings = appointments.overlapping(vetId, petId, start, end);
        List<Slot> slots = new ArrayList<>();
        for (var time = start; time.isBefore(end); time = time.plusMinutes(SLOT_MINUTES)) {
            var slotStart = time;
            var slotEnd = time.plusMinutes(SLOT_MINUTES);
            boolean occupied = bookings.stream().anyMatch(a ->
                    a.startTime.isBefore(slotEnd) && a.endTime.isAfter(slotStart));
            slots.add(new Slot(slotStart, slotEnd, !occupied));
        }
        return slots;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    View book(@Valid @RequestBody Booking input) {
        var start = input.startTime().withOffsetSameInstant(CLINIC_ZONE);
        var time = start.toLocalTime();
        if (time.isBefore(OPEN) || !time.isBefore(CLOSE) || time.getMinute() % SLOT_MINUTES != 0
                || time.getSecond() != 0 || time.getNano() != 0) {
            throw ApiException.invalid("Hãy chọn khung 30 phút trong giờ làm việc từ 08:00 đến 17:00.");
        }
        upstream.get(customers, "/api/pets/id/" + input.petId(), JsonNode.class);
        var vet = upstream.get(vets, "/api/vets/" + input.vetId(), JsonNode.class);
        var details = input.details();
        if (details != null) {
            int digits = details.contactPhone().replaceAll("[^0-9]", "").length();
            if (digits < 8 || digits > 15) throw ApiException.invalid("Số điện thoại liên hệ không hợp lệ.");
            switch (details.specialty().strip()) {
                case "Phẫu thuật" -> {
                    boolean surgical = false;
                    for (var specialty : vet.path("specialties")) {
                        if (specialty.asText().equals("Ngoại khoa")) surgical = true;
                    }
                    if (!surgical) throw ApiException.invalid("Vui lòng chọn bác sĩ Ngoại khoa cho lịch phẫu thuật.");
                }
                case "Làm đẹp", "Dịch vụ khác" -> { }
                default -> throw ApiException.invalid("Vui lòng chọn dịch vụ trong danh sách.");
            }
        }
        var end = start.plusMinutes(SLOT_MINUTES);
        for (var booking : appointments.overlapping(input.vetId(), input.petId(), start, end)) {
            throw conflict(booking.vetId.equals(input.vetId()) ? "appointment_vet_slot" : "appointment_pet_slot");
        }
        var appointment = new Appointment();
        appointment.petId = input.petId();
        appointment.vetId = input.vetId();
        appointment.startTime = start;
        appointment.endTime = end;
        appointment.status = Appointment.Status.BOOKED;
        if (details != null) {
            appointment.ownerName = details.ownerName().strip();
            appointment.contactPhone = details.contactPhone().strip();
            appointment.petBreed = details.petBreed().strip();
            appointment.specialty = details.specialty().strip();
            appointment.petCondition = details.petCondition().strip();
        }
        try {
            return new View(appointments.saveAndFlush(appointment));
        } catch (DataIntegrityViolationException error) {
            // Ràng buộc trong PostgreSQL xử lý cả khi hai request cùng vượt qua bước kiểm tra.
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException constraint && "23P01".equals(constraint.getSQLState())) {
                    throw conflict(constraint.getConstraintName());
                }
            }
            throw error;
        }
    }

    @Transactional
    @PatchMapping("/{id}")
    View update(@PathVariable @Positive long id, @Valid @RequestBody StatusChange input) {
        var appointment = appointments.lockById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy lịch hẹn."));
        if (appointment.status == input.status() && input.status() != Appointment.Status.COMPLETED) return new View(appointment);
        boolean active = appointment.status == Appointment.Status.BOOKED || appointment.status == Appointment.Status.CONFIRMED;
        boolean allowed = switch (input.status()) {
            case CONFIRMED -> appointment.status == Appointment.Status.BOOKED;
            case COMPLETED -> active || appointment.status == Appointment.Status.COMPLETED;
            case CANCELLED -> active;
            case BOOKED -> false;
        };
        if (!allowed) {
            throw ApiException.invalid("Không thể chuyển sang trạng thái lịch hẹn này.");
        }
        Long visitId = null;
        if (input.status() == Appointment.Status.COMPLETED) {
            var date = appointment.startTime.withOffsetSameInstant(CLINIC_ZONE).toLocalDate();
            if (date.isAfter(LocalDate.now(CLINIC_ZONE))) throw ApiException.invalid("Chưa đến ngày khám.");
            String description = appointment.petCondition == null || appointment.petCondition.isBlank()
                    ? "Khám theo lịch hẹn #" + id : appointment.petCondition;
            visitId = upstream.put(visits, "/api/visits/internal/for-appointment/" + id,
                    new VisitInput(appointment.petId, date, description), SavedVisit.class).id();
        }
        appointment.status = input.status();
        return new View(appointment, visitId);
    }

    private static ApiException conflict(String constraint) {
        String message = switch (constraint == null ? "" : constraint) {
            case "appointment_vet_slot" -> "Bác sĩ đã có lịch trong khung giờ này.";
            case "appointment_pet_slot" -> "Thú cưng đã có lịch trong khung giờ này.";
            default -> "Khung giờ vừa được đặt. Hãy chọn khung giờ khác.";
        };
        return new ApiException(409, "SLOT_CONFLICT", message);
    }
}
