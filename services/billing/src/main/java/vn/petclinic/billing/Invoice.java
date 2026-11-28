package vn.petclinic.billing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "invoices")
public class Invoice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    long visitId;
    Long petId;
    String ownerName;
    String petName;
    String branchName;
    String branchAddress;
    Instant createdAt;
    long total;
    boolean paid;
    @ElementCollection
    @CollectionTable(name = "invoice_items", joinColumns = @JoinColumn(name = "invoice_id"))
    @OrderColumn(name = "position")
    List<InvoiceItem> items = new ArrayList<>();
}
