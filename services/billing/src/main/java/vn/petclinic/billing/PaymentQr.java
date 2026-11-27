package vn.petclinic.billing;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

@Entity
@Table(name = "payment_qr")
class PaymentQr {
    @Id
    Integer id;
    byte[] image;
}

interface PaymentQrRepository extends JpaRepository<PaymentQr, Integer> {
    @Modifying
    @Query(value = """
            INSERT INTO payment_qr (id, image) VALUES (1, :image)
            ON CONFLICT (id) DO UPDATE SET image = EXCLUDED.image
            """, nativeQuery = true)
    void store(byte[] image);
}
