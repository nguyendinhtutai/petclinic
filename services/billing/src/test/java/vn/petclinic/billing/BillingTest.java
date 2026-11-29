package vn.petclinic.billing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BillingTest {
    private final Prices prices = mock(Prices.class);
    private final Invoices invoices = mock(Invoices.class);
    private final Upstream upstream = mock(Upstream.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(
                new BillingController(prices, invoices, upstream, new InvoicePdf(), mock(PaymentQrRepository.class),
                        "http://visits", "http://customers"))
                .setControllerAdvice(new ApiAdvice()).build();
    }

    @Test
    void calculatesAndSnapshotsPrices() throws Exception {
        when(upstream.get("http://visits", "/api/visits/1", BillingController.Visit.class))
                .thenReturn(new BillingController.Visit(2));
        when(upstream.get("http://customers", "/api/pets/id/2", BillingController.Pet.class))
                .thenReturn(new BillingController.Pet("Bông", 3));
        when(upstream.get("http://customers", "/api/owners/3", BillingController.Owner.class))
                .thenReturn(new BillingController.Owner("Nguyễn An"));
        var price = new ServicePrice();
        price.id = 1L;
        price.name = "Khám tổng quát";
        price.unitPrice = 150000;
        when(prices.findAllById(List.of(1L))).thenReturn(List.of(price));
        when(invoices.saveAndFlush(any(Invoice.class))).thenAnswer(call -> {
            Invoice invoice = call.getArgument(0);
            assertThat(invoice.petId).isEqualTo(2);
            invoice.id = 11L;
            return invoice;
        });
        mvc.perform(request()).andExpect(status().isCreated()).andExpect(jsonPath("$.total").value(300000))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150000));

        when(prices.lockById(1L)).thenReturn(Optional.of(price));
        mvc.perform(delete("/api/prices/1")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/prices/1")).andExpect(status().isNoContent());
        assertThat(price.archived).isTrue();
        mvc.perform(request()).andExpect(status().isNotFound());
        verify(invoices, times(1)).saveAndFlush(any(Invoice.class));
    }

    @Test
    void updatesExistingServiceNameAndPrice() throws Exception {
        var price = new ServicePrice();
        price.id = 4L;
        price.name = "Siêu âm";
        price.unitPrice = 300000;
        when(prices.lockById(4L)).thenReturn(Optional.of(price));

        mvc.perform(put("/api/prices/4").contentType("application/json")
                        .content("""
                            {"name":" Siêu âm tổng quát ","unitPrice":325000}
                            """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(4))
                .andExpect(jsonPath("$.name").value("Siêu âm tổng quát"))
                .andExpect(jsonPath("$.unitPrice").value(325000));
        assertThat(price.unitPrice).isEqualTo(325000);
        mvc.perform(put("/api/prices/4").contentType("application/json")
                        .content("""
                            {"name":"Siêu âm","unitPrice":-1}
                            """))
                .andExpect(status().isBadRequest());
        assertThat(price.unitPrice).isEqualTo(325000);
    }

    @Test
    void listsLegacyAndNewInvoicesForTheSelectedPetOnClinicDate() throws Exception {
        var old = invoice(11, 21, null);
        var current = invoice(12, 22, 2L);
        current.branchName = "PetClinic Hà Nội";
        current.branchAddress = "20 Hồ Tùng Mậu";
        var unrelated = invoice(13, 23, null);
        when(invoices.matching(2L, Instant.parse("2026-11-26T17:00:00Z"),
                Instant.parse("2026-11-27T17:00:00Z"), false)).thenReturn(List.of(current, unrelated, old));
        when(upstream.get("http://visits", "/api/visits?petId=2", BillingController.VisitIdentity[].class))
                .thenReturn(new BillingController.VisitIdentity[]{new BillingController.VisitIdentity(21, 2),
                        new BillingController.VisitIdentity(23, 3)});
        mvc.perform(get("/api/invoices").param("petId", "2").param("date", "2026-11-27"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(12)).andExpect(jsonPath("$[1].id").value(11))
                .andExpect(jsonPath("$[0].branchName").value("PetClinic Hà Nội"))
                .andExpect(jsonPath("$[0].branchAddress").value("20 Hồ Tùng Mậu"))
                .andExpect(jsonPath("$[1].items").doesNotExist());
    }

    private Invoice invoice(long id, long visitId, Long petId) {
        var invoice = new Invoice();
        invoice.id = id;
        invoice.visitId = visitId;
        invoice.petId = petId;
        invoice.createdAt = Instant.parse("2026-11-27T08:00:00Z");
        return invoice;
    }

    @Test
    void rejectsDuplicateInvoice() throws Exception {
        when(invoices.existsByVisitId(1)).thenReturn(true);
        mvc.perform(request()).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INVOICE_EXISTS"));
        verifyNoInteractions(upstream);
    }

    @Test
    void rejectsMissingVisit() throws Exception {
        when(upstream.get("http://visits", "/api/visits/1", BillingController.Visit.class))
                .thenThrow(ApiException.missing("Không tìm thấy lượt khám."));
        mvc.perform(request()).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void downloadsPdfWithVietnameseText() throws Exception {
        var invoice = new Invoice();
        invoice.id = 1L;
        invoice.ownerName = "Nguyễn An";
        invoice.petName = "Bông";
        invoice.createdAt = Instant.parse("2024-06-15T08:00:00Z");
        when(invoices.findById(1L)).thenReturn(Optional.of(invoice));
        byte[] bytes = mvc.perform(get("/api/invoices/1/pdf")).andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf")).andReturn().getResponse().getContentAsByteArray();
        assertThat(bytes).hasSizeGreaterThan(100);
        var pdf = new PdfReader(bytes);
        try {
            assertThat(new PdfTextExtractor(pdf).getTextFromPage(1)).contains("HÓA ĐƠN PHÒNG KHÁM THÚ Y", "Nguyễn An");
        } finally {
            pdf.close();
        }
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request() {
        return post("/api/invoices").contentType("application/json")
                .content("""
                    {"visitId":1,"items":[{"priceId":1,"quantity":2}]}
                    """);
    }
}
