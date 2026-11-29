package vn.petclinic.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

interface Prices extends JpaRepository<ServicePrice, Long> {
    List<ServicePrice> findByArchivedFalse(Sort sort);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ServicePrice p where p.id = :id")
    java.util.Optional<ServicePrice> lockById(long id);
}
interface Invoices extends JpaRepository<Invoice, Long> {
    boolean existsByVisitId(long visitId);

    @Query("""
            select i from Invoice i
            where (:petId is null or i.petId = :petId or i.petId is null)
                and i.createdAt >= coalesce(:start, i.createdAt)
                and (i.createdAt < :end or :allDays = true)
            order by i.createdAt desc, i.id desc
            """)
    List<Invoice> matching(Long petId, Instant start, Instant end, boolean allDays);
}

@RestController
@RequestMapping("/api")
class BillingController {
    record PriceView(long id, String name, long unitPrice) {}
    record PriceInput(@NotBlank @Size(max = 120) String name, @NotNull @PositiveOrZero @Max(1000000000) Long unitPrice) {}
    record Payment(@NotNull Boolean paid) {}
    record LineInput(@NotNull @Positive Long priceId, @NotNull @Min(1) @Max(1000) Integer quantity) {}
    record InvoiceInput(@NotNull @Positive Long visitId,
                        @NotEmpty @Size(max = 100) List<@NotNull @Valid LineInput> items,
                        @Size(max = 120) String branchName, @Size(max = 240) String branchAddress) {}
    record Visit(long petId) {}
    record VisitIdentity(long id, long petId) {}
    record InvoiceSummary(long id, long visitId, String ownerName, String petName, Instant createdAt, long total, boolean paid,
                          String branchName, String branchAddress) {
        InvoiceSummary(Invoice value) {
            this(value.id, value.visitId, value.ownerName, value.petName, value.createdAt, value.total, value.paid,
                    value.branchName, value.branchAddress);
        }
    }
    record Pet(String name, long ownerId) {}
    record Owner(String name) {}
    record Line(long priceId, String name, int quantity, long unitPrice, long lineTotal) {
        Line(InvoiceItem item) { this(item.priceId, item.name, item.quantity, item.unitPrice, item.lineTotal); }
    }
    record InvoiceView(long id, long visitId, String ownerName, String petName,
                       Instant createdAt, long total, boolean paid, List<Line> items, String branchName, String branchAddress) {
        InvoiceView(Invoice invoice) {
            this(invoice.id, invoice.visitId, invoice.ownerName, invoice.petName, invoice.createdAt,
                    invoice.total, invoice.paid, invoice.items.stream().map(Line::new).toList(), invoice.branchName, invoice.branchAddress);
        }
    }

    private final Prices prices;
    private final Invoices invoices;
    private final Upstream upstream;
    private final InvoicePdf pdf;
    private final PaymentQrRepository paymentQr;
    private final String visits;
    private final String customers;

    BillingController(Prices prices, Invoices invoices, Upstream upstream, InvoicePdf pdf, PaymentQrRepository paymentQr,
                      @Value("${clinic.visits-url}") String visits,
                      @Value("${clinic.customers-url}") String customers) {
        this.prices = prices;
        this.invoices = invoices;
        this.upstream = upstream;
        this.pdf = pdf;
        this.paymentQr = paymentQr;
        this.visits = visits;
        this.customers = customers;
    }

    @GetMapping("/prices")
    List<PriceView> prices() {
        return prices.findByArchivedFalse(Sort.by("id")).stream()
                .map(price -> new PriceView(price.id, price.name, price.unitPrice)).toList();
    }

    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.CREATED)
    PriceView addPrice(@Valid @RequestBody PriceInput input) {
        var price = new ServicePrice();
        price.name = input.name().strip();
        price.unitPrice = input.unitPrice();
        var saved = prices.save(price);
        return new PriceView(saved.id, saved.name, saved.unitPrice);
    }

    @Transactional
    @PutMapping("/prices/{id}")
    PriceView updatePrice(@PathVariable @Positive long id, @Valid @RequestBody PriceInput input) {
        var price = prices.lockById(id).filter(item -> !item.archived)
                .orElseThrow(() -> ApiException.missing("Không tìm thấy dịch vụ trong bảng giá."));
        price.name = input.name().strip();
        price.unitPrice = input.unitPrice();
        return new PriceView(price.id, price.name, price.unitPrice);
    }

    @Transactional
    @DeleteMapping("/prices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removePrice(@PathVariable @Positive long id) {
        var price = prices.lockById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy dịch vụ trong bảng giá."));
        price.archived = true;
    }

    @Transactional
    @PatchMapping("/invoices/{id}/payment")
    InvoiceView updatePayment(@PathVariable @Positive long id, @Valid @RequestBody Payment input) {
        var invoice = invoices.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy hóa đơn."));
        invoice.paid = input.paid();
        return new InvoiceView(invoice);
    }

    @GetMapping(value = "/internal/payment-qr", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> paymentQr() {
        return paymentQr.findById(1).map(qr -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(qr.image))
                .orElseThrow(() -> ApiException.missing("Shop chưa cài mã QR thanh toán."));
    }

    @Transactional
    @PutMapping(value = "/internal/payment-qr", consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setPaymentQr(jakarta.servlet.http.HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(512 * 1024 + 1);
        if (bytes.length > 512 * 1024) throw ApiException.invalid("Ảnh QR tối đa 512 KB.");
        try (var source = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(source);
            if (!readers.hasNext()) throw ApiException.invalid("Ảnh QR cần ở định dạng PNG hoặc JPEG.");
            var reader = readers.next();
            try {
                reader.setInput(source);
                if (!List.of("png", "jpeg").contains(reader.getFormatName().toLowerCase(java.util.Locale.ROOT))
                        || reader.getWidth(0) > 1600 || reader.getHeight(0) > 1600)
                    throw ApiException.invalid("Dùng ảnh QR PNG hoặc JPEG tối đa 1600 × 1600 px.");
                var output = new ByteArrayOutputStream();
                ImageIO.write(reader.read(0), "png", output);
                paymentQr.store(output.toByteArray());
            } finally {
                reader.dispose();
            }
        } catch (IOException error) {
            throw ApiException.invalid("Không đọc được ảnh QR.");
        }
    }

    @PostMapping("/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    InvoiceView issue(@Valid @RequestBody InvoiceInput input) {
        if (invoices.existsByVisitId(input.visitId())) throw duplicate();
        var visit = upstream.get(visits, "/api/visits/" + input.visitId(), Visit.class);
        var pet = upstream.get(customers, "/api/pets/id/" + visit.petId(), Pet.class);
        var owner = upstream.get(customers, "/api/owners/" + pet.ownerId(), Owner.class);
        var invoice = new Invoice();
        invoice.visitId = input.visitId();
        invoice.petId = visit.petId();
        invoice.petName = pet.name();
        invoice.branchName = input.branchName();
        invoice.branchAddress = input.branchAddress();
        invoice.ownerName = owner.name();
        invoice.createdAt = Instant.now();

        var catalog = new HashMap<Long, ServicePrice>();
        prices.findAllById(input.items().stream().map(LineInput::priceId).distinct().toList()).stream()
                .filter(price -> !price.archived)
                .forEach(price -> catalog.put(price.id, price));
        for (var inputLine : input.items()) {
            var price = catalog.get(inputLine.priceId());
            if (price == null) throw ApiException.missing("Không tìm thấy dịch vụ trong bảng giá.");
            var item = new InvoiceItem();
            item.priceId = price.id;
            item.name = price.name;
            item.quantity = inputLine.quantity();
            item.unitPrice = price.unitPrice;
            try {
                item.lineTotal = Math.multiplyExact(item.unitPrice, item.quantity);
                invoice.total = Math.addExact(invoice.total, item.lineTotal);
            } catch (ArithmeticException error) {
                throw ApiException.invalid("Tổng tiền vượt giới hạn cho phép.");
            }
            invoice.items.add(item);
        }
        try {
            return new InvoiceView(invoices.saveAndFlush(invoice));
        } catch (DataIntegrityViolationException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException constraint
                        && "invoice_visit_unique".equals(constraint.getConstraintName())) throw duplicate();
            }
            throw error;
        }
    }

    @Transactional(readOnly = true)
    @GetMapping("/invoices")
    List<InvoiceSummary> list(@RequestParam(required = false) @Positive Long petId,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        var offset = ZoneOffset.ofHours(7);
        var start = date == null ? null : date.atStartOfDay().toInstant(offset);
        var end = date == null ? null : date.plusDays(1).atStartOfDay().toInstant(offset);
        var matches = invoices.matching(petId, start, end, date == null);
        Set<Long> legacyVisits = Set.of();
        if (petId != null && matches.stream().anyMatch(invoice -> invoice.petId == null)) {
            var history = upstream.get(visits, "/api/visits?petId=" + petId, VisitIdentity[].class);
            legacyVisits = Arrays.stream(history).filter(visit -> visit.petId() == petId)
                    .map(VisitIdentity::id).collect(Collectors.toSet());
        }
        var legacy = legacyVisits;
        return matches.stream().filter(invoice -> petId == null || petId.equals(invoice.petId) || legacy.contains(invoice.visitId))
                .map(InvoiceSummary::new).toList();
    }

    @Transactional(readOnly = true)
    @GetMapping("/invoices/{id}")
    InvoiceView find(@PathVariable @Positive long id) {
        return new InvoiceView(invoices.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy hóa đơn.")));
    }

    @Transactional(readOnly = true)
    @GetMapping("/invoices/{id}/for-pet/{petId}")
    InvoiceView findForPet(@PathVariable @Positive long id, @PathVariable @Positive long petId) {
        var invoice = invoices.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy hóa đơn."));
        long actual = invoice.petId == null ? upstream.get(visits, "/api/visits/" + invoice.visitId, Visit.class).petId()
                : invoice.petId;
        if (actual != petId) throw ApiException.missing("Không tìm thấy hóa đơn.");
        return new InvoiceView(invoice);
    }

    @Transactional(readOnly = true)
    @GetMapping(value = "/invoices/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> download(@PathVariable @Positive long id) throws Exception {
        var invoice = find(id);
        byte[] qr = invoice.paid() ? null : paymentQr.findById(1).map(value -> value.image).orElse(null);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=hoa-don-" + id + ".pdf")
                .body(pdf.render(invoice, qr));
    }

    private static ApiException duplicate() {
        return new ApiException(409, "INVOICE_EXISTS", "Lượt khám này đã có hóa đơn.");
    }
}
