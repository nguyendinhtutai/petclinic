package vn.petclinic.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GatewayTest {
    private final Upstream upstream = mock(Upstream.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var gateway = new GatewayController(upstream, "http://customers", "http://vets", "http://visits",
                "http://appointments", "http://billing");
        mvc = MockMvcBuilders.standaloneSetup(gateway, new PublicPage()).setControllerAdvice(new ApiAdvice())
                .addFilters(new ApiKeyFilter("CHANGE_ME", new ObjectMapper())).build();
        when(upstream.get("http://customers", "/api/pets/code/PET-000001", GatewayController.Pet.class))
                .thenReturn(new GatewayController.Pet(1, "PET-000001", "Mít", LocalDate.of(2021, 4, 5), 1, 2));
    }

    @Test
    void returnsPartialPublicDetailsWhenVisitsFails() throws Exception {
        when(upstream.get("http://visits", "/api/visits?petId=1", GatewayController.Visit[].class))
                .thenThrow(new ApiException(503, "UPSTREAM_UNAVAILABLE", "Tạm ngừng."));
        mvc.perform(get("/api/public/pets/PET-000001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.visitsAvailable").value(false)).andExpect(jsonPath("$.visits").isEmpty())
                .andExpect(jsonPath("$.owner").doesNotExist()).andExpect(jsonPath("$.pet.ownerId").doesNotExist());
        verify(upstream, times(3)).get("http://visits", "/api/visits?petId=1", GatewayController.Visit[].class);
    }

    @Test
    void protectsAndRoutesInternalRequests() throws Exception {
        mvc.perform(get("/api/owners")).andExpect(status().isUnauthorized());
        when(upstream.exchange(eq("http://customers"), eq("/api/owners?q=An"), eq(HttpMethod.GET),
                isNull(), any(byte[].class))).thenReturn(ResponseEntity.ok("[]".getBytes()));
        mvc.perform(get("/api/owners?q=An").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(content().string("[]"));
    }

    @Test
    void redirectsQrToPublicPage() throws Exception {
        mvc.perform(get("/pet/PET-000001")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/pet.html?code=PET-000001"));
    }
}
