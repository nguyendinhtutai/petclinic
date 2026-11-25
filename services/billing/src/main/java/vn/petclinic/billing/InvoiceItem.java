package vn.petclinic.billing;

import jakarta.persistence.*;

@Embeddable
public class InvoiceItem {
    long priceId;
    String name;
    int quantity;
    long unitPrice;
    long lineTotal;
}
