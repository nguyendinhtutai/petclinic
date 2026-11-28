package vn.petclinic.billing;

import jakarta.persistence.*;

@Entity
@Table(name = "service_prices")
public class ServicePrice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    String name;
    long unitPrice;
    boolean archived;
}
