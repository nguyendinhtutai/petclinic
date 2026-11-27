package vn.petclinic.appointments;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "appointments")
public class Appointment {
    enum Status { BOOKED, CONFIRMED, COMPLETED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    Long petId;
    Long vetId;
    OffsetDateTime startTime;
    OffsetDateTime endTime;
    @Enumerated(EnumType.STRING)
    Status status;
}
