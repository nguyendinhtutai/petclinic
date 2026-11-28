package vn.petclinic.vets;

import jakarta.persistence.*;
import java.util.Set;

@Entity
@Table(name = "vets")
public class Vet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    String name;
    String portrait;
    String caption;
    @ElementCollection
    @CollectionTable(name = "vet_specialties", joinColumns = @JoinColumn(name = "vet_id"))
    @Column(name = "specialty")
    Set<String> specialties;
}
