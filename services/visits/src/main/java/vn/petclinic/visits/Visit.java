package vn.petclinic.visits;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "visits")
public class Visit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    Long petId;
    Long appointmentId;
    LocalDate visitDate;
    String description;
}
