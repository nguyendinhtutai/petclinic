package vn.petclinic.customers;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "pets")
public class Pet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(updatable = false)
    String petCode;
    String name;
    String breed;
    LocalDate birthDate;
    Long typeId;
    Long ownerId;
}
