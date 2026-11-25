package vn.petclinic.customers;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface Owners extends JpaRepository<Owner, Long> {
    List<Owner> findByNameContainingIgnoreCaseOrPhoneContainingOrderById(String name, String phone);
}

interface Pets extends JpaRepository<Pet, Long> {
    Optional<Pet> findByPetCode(String petCode);
    List<Pet> findByOwnerIdOrderById(long ownerId);
}

interface PetTypes extends JpaRepository<PetType, Long> {}
