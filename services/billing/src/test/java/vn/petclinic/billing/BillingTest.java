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
                new BillingController(prices, invoices, upstream, new InvoicePdf(), "http://visits", "http://customers"))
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
            invoice.id = 11L;
            return invoice;
        });
        mvc.perform(request()).andExpect(status().isCreated()).andExpect(jsonPath("$.total").value(300000))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150000));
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
