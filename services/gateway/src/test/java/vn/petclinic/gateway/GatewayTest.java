package vn.petclinic.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GatewayTest {
    private static final String TEST_PASSWORD_HASH = "cGV0Y2xpbmljLWxvY2FsIQ==:xg3EZCCzLnbpRfvSKGBS21Oo/OeP931Gjs8H/FjYt5s=";
    private static final String TEST_LOGIN = """
            {"username":"nhanvien","password":"CHANGE_ME"}
            """;
    private final Upstream upstream = mock(Upstream.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var gateway = new GatewayController(upstream, "http://customers", "http://vets", "http://visits",
                "http://appointments", "http://billing");
        mvc = MockMvcBuilders.standaloneSetup(gateway, new PublicPage(), new ClinicLogin("nhanvien", TEST_PASSWORD_HASH))
                .setControllerAdvice(new ApiAdvice())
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

    @Test
    void staffSessionProtectsChangesAndEndsOnLogout() throws Exception {
        mvc.perform(get("/api/auth/session")).andExpect(status().isUnauthorized());
        var json = new ObjectMapper();
        var signedIn = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(TEST_LOGIN))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.username").value("nhanvien")).andReturn();
        var session = (MockHttpSession) signedIn.getRequest().getSession(false);
        String csrf = json.readTree(signedIn.getResponse().getContentAsString()).get("csrfToken").asText();

        mvc.perform(get("/api/auth/session").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.csrfToken").value(csrf));
        when(upstream.exchange(eq("http://customers"), eq("/api/owners"), eq(HttpMethod.GET),
                isNull(), any(byte[].class))).thenReturn(ResponseEntity.ok("[]".getBytes()));
        mvc.perform(get("/api/owners").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/owners").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").session(session).header("X-CSRF-Token", "incorrect"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").session(session).header("X-CSRF-Token", csrf))
                .andExpect(status().isNoContent());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
        mvc.perform(get("/api/owners")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsRepeatedFailedLogins() throws Exception {
        String invalid = TEST_LOGIN.replace("CHANGE_ME", "incorrect");
        for (int attempt = 0; attempt < 8; attempt++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isTooManyRequests());
    }
}
