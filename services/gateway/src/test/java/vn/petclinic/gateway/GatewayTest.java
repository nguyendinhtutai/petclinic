package vn.petclinic.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
                "http://appointments", "http://billing", new ObjectMapper().findAndRegisterModules());
        var login = new ClinicLogin("nhanvien", TEST_PASSWORD_HASH, "khachhang", TEST_PASSWORD_HASH, 2,
                upstream, new ObjectMapper(), "http://customers");
        mvc = MockMvcBuilders.standaloneSetup(gateway, new PublicPage(), login)
                .setControllerAdvice(new ApiAdvice())
                .addFilters(new ApiKeyFilter("CHANGE_ME", new ObjectMapper())).build();
        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/legacy-shop"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.ok(("""
                        {"username":"nhanvien","workspaceKey":"%s"}
                        """.formatted(WorkspaceContext.MAIN_CLINIC)).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        when(upstream.get("http://customers", "/api/internal/clinic-branches/" + WorkspaceContext.MAIN_CLINIC,
                GatewayController.Branch.class)).thenThrow(ApiException.missing("Cơ sở chưa công bố."));
        when(upstream.get("http://customers", "/api/pets/code/PET-000001", GatewayController.Pet.class))
                .thenReturn(new GatewayController.Pet(1, "PET-000001", "Mít", LocalDate.of(2021, 4, 5), 1, 2, "Poodle"));
        when(upstream.get("http://customers", "/api/internal/clinic-branches/pets/1", GatewayController.BranchPet[].class))
                .thenReturn(new GatewayController.BranchPet[0]);
    }

    @Test
    void returnsPartialPublicDetailsWhenVisitsFails() throws Exception {
        when(upstream.get("http://customers", "/api/owners/2", GatewayController.Owner.class))
                .thenReturn(new GatewayController.Owner(2, "Nguyễn Văn An", "0900000000", "Hà Nội"));
        when(upstream.get("http://customers", "/api/pets/types", GatewayController.PetType[].class))
                .thenReturn(new GatewayController.PetType[]{new GatewayController.PetType(1, "Chó")});
        when(upstream.get("http://visits", "/api/visits?petId=1", GatewayController.Visit[].class))
                .thenThrow(new ApiException(503, "UPSTREAM_UNAVAILABLE", "Tạm ngừng."));
        mvc.perform(get("/api/public/pets/PET-000001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.visitsAvailable").value(false)).andExpect(jsonPath("$.visits").isEmpty())
                .andExpect(jsonPath("$.ownerName").value("An")).andExpect(jsonPath("$.species").value("Chó"))
                .andExpect(jsonPath("$.pet.breed").value("Poodle")).andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.address").doesNotExist()).andExpect(jsonPath("$.owner").doesNotExist())
                .andExpect(jsonPath("$.pet.ownerId").doesNotExist());
        verify(upstream, times(3)).get("http://visits", "/api/visits?petId=1", GatewayController.Visit[].class);
    }

    @Test
    void publicPetIncludesVisitsForItsLinkedBranchPet() throws Exception {
        String branch = "1".repeat(32);
        when(upstream.get("http://customers", "/api/owners/2", GatewayController.Owner.class))
                .thenReturn(new GatewayController.Owner(2, "Nguyễn Văn An", "0900000000", "Hà Nội"));
        when(upstream.get("http://customers", "/api/pets/types", GatewayController.PetType[].class))
                .thenReturn(new GatewayController.PetType[]{new GatewayController.PetType(1, "Chó")});
        when(upstream.get("http://customers", "/api/internal/clinic-branches/pets/1", GatewayController.BranchPet[].class))
                .thenReturn(new GatewayController.BranchPet[]{new GatewayController.BranchPet(branch, "Shop", null, 21)});
        when(upstream.get("http://visits", "/api/visits?petId=1", GatewayController.Visit[].class))
                .thenReturn(new GatewayController.Visit[0]);
        when(upstream.get("http://visits", "/api/visits?petId=21", GatewayController.Visit[].class))
                .thenAnswer(call -> {
                    org.assertj.core.api.Assertions.assertThat(WorkspaceContext.current()).isEqualTo(branch);
                    return new GatewayController.Visit[]{new GatewayController.Visit(5, 21,
                            LocalDate.of(2026, 11, 30), "Private appointment notes")};
                });
        mvc.perform(get("/api/public/pets/PET-000001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.visitsAvailable").value(true))
                .andExpect(jsonPath("$.visits.length()").value(1))
                .andExpect(jsonPath("$.visits[0].description").value("Đã khám tại cơ sở"))
                .andExpect(jsonPath("$.visits[0].petId").doesNotExist());
        org.assertj.core.api.Assertions.assertThat(WorkspaceContext.current()).isNull();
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
                .andExpect(jsonPath("$.username").value("nhanvien"))
                .andExpect(jsonPath("$.role").value("SHOP")).andReturn();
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

    @Test
    void customerSessionOnlyReadsItsOwnPetsAndAppointments() throws Exception {
        String credentials = """
                {"username":"khachhang","password":"CHANGE_ME","role":"CUSTOMER"}
                """;
        var signedIn = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.ownerId").doesNotExist()).andReturn();
        var session = (MockHttpSession) signedIn.getRequest().getSession(false);
        mvc.perform(get("/api/owners").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/pet-details/PET-000001").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/invoices").session(session)).andExpect(status().isForbidden());
        mvc.perform(put("/api/customer/display-name").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"New name\"}"))
                .andExpect(status().isForbidden());
        var namePath = "/api/internal/owners/2/display-name";
        var nameBody = "{\"displayName\":\"New name\"}";
        when(upstream.get("http://customers", namePath, GatewayController.DisplayName.class))
                .thenReturn(new GatewayController.DisplayName("Original name"));
        when(upstream.exchange(eq("http://customers"), eq(namePath), eq(HttpMethod.PUT),
                eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.ok(nameBody.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        mvc.perform(get("/api/customer/display-name").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Original name"));
        mvc.perform(put("/api/customer/display-name").session(session)
                        .header("X-CSRF-Token", new ObjectMapper().readTree(signedIn.getResponse().getContentAsString())
                                .path("csrfToken").asText())
                        .contentType(MediaType.APPLICATION_JSON).content(nameBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("New name"));

        var own = new GatewayController.Pet(1, "PET-000001", "Mít", LocalDate.of(2021, 4, 5), 1, 2, null);
        var other = new GatewayController.Pet(9, "PET-000009", "Mây", LocalDate.of(2022, 1, 4), 1, 3, null);
        when(upstream.get("http://customers", "/api/pets?ownerId=2", GatewayController.Pet[].class))
                .thenReturn(new GatewayController.Pet[]{own, other});
        when(upstream.get("http://customers", "/api/pets/code/PET-000001", GatewayController.Pet.class)).thenReturn(own);
        when(upstream.get("http://customers", "/api/pets/code/PET-000009", GatewayController.Pet.class)).thenReturn(other);
        when(upstream.exchange("http://customers", "/api/pets/PET-000001/qr", HttpMethod.GET, null, null))
                .thenReturn(ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(new byte[]{1, 2, 3}));
        var start = OffsetDateTime.parse("2026-11-26T14:00:00+07:00");
        when(upstream.get("http://appointments", "/api/appointments?petId=1", GatewayController.Appointment[].class))
                .thenReturn(new GatewayController.Appointment[]{
                        new GatewayController.Appointment(11, 1, start, start.plusMinutes(30), "BOOKED", null),
                        new GatewayController.Appointment(99, 9, start, start.plusMinutes(30), "CANCELLED", null)});

        when(upstream.get("http://customers", "/api/internal/clinic-branches/pets/1", GatewayController.BranchPet[].class))
                .thenReturn(new GatewayController.BranchPet[0]);
        mvc.perform(get("/api/customer/pets?ownerId=3").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].petCode").value("PET-000001"));
        mvc.perform(get("/api/customer/pets/PET-000001/appointments").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(11))
                .andExpect(jsonPath("$[0].status").value("BOOKED"));
        mvc.perform(get("/api/customer/pets/PET-000009/appointments").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/pets/PET-000009/invoices?date=2026-11-26").session(session)).andExpect(status().isNotFound());
        var json = new ObjectMapper();
        String otherBranch = "1".repeat(32);
        when(upstream.get("http://customers", "/api/internal/clinic-branches/main", GatewayController.Branch.class))
                .thenReturn(new GatewayController.Branch(WorkspaceContext.MAIN_CLINIC, "Main Clinic", null));
        when(upstream.get("http://customers", "/api/internal/clinic-branches/pets/1", GatewayController.BranchPet[].class))
                .thenReturn(new GatewayController.BranchPet[]{
                        new GatewayController.BranchPet(otherBranch, "Second Clinic", "20 Main Street", 21)});
        when(upstream.get("http://billing", "/api/invoices?petId=1&date=2026-11-26", com.fasterxml.jackson.databind.JsonNode.class))
                .thenAnswer(call -> {
                    org.assertj.core.api.Assertions.assertThat(WorkspaceContext.current()).isNull();
                    return json.readTree("[{\"id\":4,\"paid\":false,\"createdAt\":\"2026-11-26T07:00:00Z\"}]");
                });
        when(upstream.get("http://billing", "/api/invoices?petId=21&date=2026-11-26", com.fasterxml.jackson.databind.JsonNode.class))
                .thenAnswer(call -> {
                    org.assertj.core.api.Assertions.assertThat(WorkspaceContext.current()).isEqualTo(otherBranch);
                    return json.readTree("[{\"id\":4,\"paid\":true,\"createdAt\":\"2026-11-26T08:00:00Z\"}]");
                });
        mvc.perform(get("/api/customer/pets/PET-000001/invoices?date=2026-11-26").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].invoice.paid").value(true))
                .andExpect(jsonPath("$[0].branch.name").value("Second Clinic"))
                .andExpect(jsonPath("$[1].invoice.paid").value(false))
                .andExpect(jsonPath("$[1].branch.name").value("Main Clinic"));
        when(upstream.get("http://billing", "/api/invoices/4/for-pet/21", com.fasterxml.jackson.databind.JsonNode.class))
                .thenAnswer(call -> {
                    org.assertj.core.api.Assertions.assertThat(WorkspaceContext.current()).isEqualTo(otherBranch);
                    return json.createObjectNode().put("paid", true);
                });
        mvc.perform(get("/api/customer/pets/PET-000001/invoices/4").param("branchId", otherBranch).session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.paid").value(true));
        when(upstream.get("http://billing", "/api/invoices/4/for-pet/1", com.fasterxml.jackson.databind.JsonNode.class))
                .thenReturn(json.createObjectNode().put("paid", false));
        when(upstream.get("http://billing", "/api/invoices/5/for-pet/1", com.fasterxml.jackson.databind.JsonNode.class))
                .thenReturn(json.createObjectNode().put("paid", true));
        when(upstream.get("http://billing", "/api/invoices/6/for-pet/1", com.fasterxml.jackson.databind.JsonNode.class))
                .thenThrow(ApiException.missing("Không tìm thấy hóa đơn."));
        when(upstream.exchange("http://billing", "/api/internal/payment-qr", HttpMethod.GET, null, null))
                .thenReturn(ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(new byte[]{4, 5, 6}));
        mvc.perform(get("/api/customer/pets/PET-000001/invoices/4/payment-qr")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/customer/pets/PET-000009/invoices/4/payment-qr").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/pets/PET-000001/invoices/5/payment-qr").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/pets/PET-000001/invoices/6/payment-qr").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/pets/PET-000001/invoices/4/payment-qr").session(session))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(new byte[]{4, 5, 6}));
        verify(upstream).exchange("http://billing", "/api/internal/payment-qr", HttpMethod.GET, null, null);
        mvc.perform(get("/api/customer/pets/PET-000001/qr").session(session)).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG)).andExpect(content().bytes(new byte[]{1, 2, 3}));
        mvc.perform(get("/api/customer/pets/PET-000009/qr").session(session)).andExpect(status().isNotFound());
        var csrf = new ObjectMapper().readTree(signedIn.getResponse().getContentAsString()).get("csrfToken").asText();
        mvc.perform(post("/api/customer/pets/PET-000009/appointments").session(session).header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"branchId\":\"test\",\"vetId\":1,\"startTime\":\"2026-11-26T14:00:00+07:00\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/customer/pets/PET-000001/appointments").session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"branchId\":\"test\",\"vetId\":1,\"startTime\":\"2026-11-26T14:00:00+07:00\"}"))
                .andExpect(status().isForbidden());
        verify(upstream, never()).exchange(eq("http://appointments"), eq("/api/appointments"),
                eq(HttpMethod.POST), anyString(), any(byte[].class));
        mvc.perform(patch("/api/customer/pets/PET-000001/appointments/99").session(session).header("X-CSRF-Token", csrf))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/customer/pets/PET-000009/appointments/99").session(session).header("X-CSRF-Token", csrf))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/customer/pets/PET-000001/appointments/11").session(session))
                .andExpect(status().isForbidden());
        verify(upstream, never()).exchange(eq("http://appointments"), eq("/api/appointments/99"),
                eq(HttpMethod.PATCH), anyString(), any(byte[].class));
        when(upstream.exchange(eq("http://appointments"), eq("/api/appointments/11"), eq(HttpMethod.PATCH),
                eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class))).thenAnswer(call -> {
                    var payload = new ObjectMapper().readTree(call.getArgument(4, byte[].class));
                    org.junit.jupiter.api.Assertions.assertEquals("CANCELLED", payload.get("status").asText());
                    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                            .body("{\"status\":\"CANCELLED\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                });
        mvc.perform(patch("/api/customer/pets/PET-000001/appointments/11").session(session).header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        verify(upstream, never()).get("http://appointments", "/api/appointments?petId=9", GatewayController.Appointment[].class);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(credentials.replace("CUSTOMER", "SHOP"))).andExpect(status().isUnauthorized());
    }

    @Test
    void customerCanCreatePetWithOwnerFromSessionOnly() throws Exception {
        var account = post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"khachhang\",\"password\":\"CHANGE_ME\",\"role\":\"CUSTOMER\"}");
        var signedIn = mvc.perform(account).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) signedIn.getRequest().getSession(false);
        var json = new ObjectMapper();
        var csrf = json.readTree(signedIn.getResponse().getContentAsByteArray()).get("csrfToken").asText();
        when(upstream.exchange(eq("http://customers"), eq("/api/pets"), eq(HttpMethod.POST),
                eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class))).thenAnswer(call -> {
                    var data = json.readTree(call.getArgument(4, byte[].class));
                    org.junit.jupiter.api.Assertions.assertEquals(2, data.get("ownerId").asInt());
                    return ResponseEntity.status(201).contentType(MediaType.APPLICATION_JSON).body("""
                            {"id":9,"name":"Mi","petCode":"PET-000009","ownerId":2,"typeId":1,"birthDate":"2021-04-05"}
                            """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                });
        var data = """
                {"name":"Mi","birthDate":"2021-04-05","typeId":1,"ownerId":100}
                """;
        mvc.perform(post("/api/customer/pets").session(session).contentType(MediaType.APPLICATION_JSON).content(data))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/customer/pets").session(session).header("X-CSRF-Token", csrf)
                .contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.petCode").value("PET-000009")).andExpect(jsonPath("$.ownerId").doesNotExist());
    }

    @Test
    void registersShopByEmailAndRestrictsRequestsToItsWorkspace() throws Exception {
        var signup = """
                {"email":"shop@example.com","phone":"0900000001","password":"abc123","role":"SHOP","displayName":"Shop mới"}
                """;
        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/SHOP"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.status(201).build());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(signup))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.approved").value(true));
        var workspace = "1".repeat(32);
        when(upstream.get("http://customers", "/api/internal/clinic-accounts/by-email?role=SHOP&email=shop%40example.com",
                ClinicLogin.StoredAccount.class))
                .thenReturn(new ClinicLogin.StoredAccount(TEST_PASSWORD_HASH, null, false, "shop", "shop@example.com",
                        "Shop mới", null, workspace));
        var signedIn = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(TEST_LOGIN.replace("nhanvien", "shop@example.com")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.approved").value(true))
                .andExpect(jsonPath("$.administrator").doesNotExist()).andExpect(jsonPath("$.workspaceKey").doesNotExist())
                .andReturn();
        var session = (MockHttpSession) signedIn.getRequest().getSession(false);
        when(upstream.exchange(eq("http://customers"), eq("/api/owners"), eq(HttpMethod.GET),
                isNull(), any(byte[].class))).thenAnswer(call -> {
                    org.junit.jupiter.api.Assertions.assertEquals(workspace, WorkspaceContext.current());
                    return ResponseEntity.ok("[]".getBytes());
                });
        mvc.perform(get("/api/owners").session(session).header(WorkspaceContext.HEADER, "2".repeat(32)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/internal/clinic-accounts/SHOP/shop").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/public/workspaces/" + workspace + "/pets/PET-000001"))
                .andExpect(status().isNotFound());
    }

    @Test
    void registrationRequiresAtLeastSixPasswordCharactersIncludingLettersAndNumbers() throws Exception {
        for (var password : new String[]{"abc12", "abcdef", "123456"}) {
            var invalidSignup = """
                    {"email":"shop@example.com","phone":"0900000001","password":"%s","role":"SHOP","displayName":"Shop mới"}
                    """.formatted(password);
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(invalidSignup))
                    .andExpect(status().isBadRequest());
        }
        verify(upstream, never()).exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/SHOP"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class));

        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/SHOP"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.status(201).build());
        for (var password : new String[]{"abc123", "MyPass123456789"}) {
            var signup = """
                    {"email":"shop@example.com","phone":"0900000001","password":"%s","role":"SHOP","displayName":"Shop mới"}
                    """.formatted(password);
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(signup))
                    .andExpect(status().isCreated());
        }
        verify(upstream, times(2)).exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/SHOP"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class));
    }

    @Test
    void exposesGoogleConfigurationAndKeepsGoogleLoginPublicWhenUnconfigured() throws Exception {
        mvc.perform(get("/api/auth/config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.googleClientId").value(""));
        mvc.perform(post("/api/auth/google").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"valid-looking-token\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("GOOGLE_NOT_CONFIGURED"));
        mvc.perform(post("/api/auth/google/link").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"valid-looking-token\",\"username\":\"khachhang\",\"password\":\"CHANGE_ME\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("GOOGLE_NOT_CONFIGURED"));
    }

    @Test
    void registersCustomerEmailAndHandlesPublicPasswordResetCompletion() throws Exception {
        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/CUSTOMER"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.status(201).build());
        var signup = """
                {"username":"newcustomer","password":"Pet123","role":"CUSTOMER","displayName":"New Customer",
                 "email":"newcustomer@gmail.com","phone":"0900000002"}
                """;
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(signup))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"username":"withoutmail","password":"Pet123","role":"CUSTOMER","displayName":"No Email",
                 "phone":"0900000002","address":"Hà Nội"}
                """)).andExpect(status().isBadRequest());

        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/password-reset/complete"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.status(204).body(new byte[0]));
        mvc.perform(post("/api/auth/password-reset/complete").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"one-time-token\",\"password\":\"Pet12345\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void emailsCodeAndReturnsOnlyAnOpaqueChallengeForAnyAddress() throws Exception {
        var mail = mock(org.springframework.mail.javamail.JavaMailSender.class);
        var json = new ObjectMapper();
        var login = new ClinicLogin("", "", "", "", 0, upstream, json, "http://customers",
                "", "https://petclinic.example.com", "support@example.com", "smtp.example.com", "", mail);
        var reset = MockMvcBuilders.standaloneSetup(login).setControllerAdvice(new ApiAdvice()).build();
        String issue = "/api/internal/clinic-accounts/password-reset/issue";
        when(upstream.exchange(eq("http://customers"), eq(issue), eq(HttpMethod.POST),
                eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.ok("""
                        {"email":"shop@example.com","displayName":"Example Shop"}
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .thenReturn(ResponseEntity.notFound().build());
        var response = reset.perform(post("/api/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"role":"SHOP","email":"shop@example.com"}
                            """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").doesNotExist()).andReturn().getResponse();
        var sent = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        var message = sent.getValue();
        org.assertj.core.api.Assertions.assertThat(message.getTo()).containsExactly("shop@example.com");
        var code = java.util.regex.Pattern.compile("(?m): ([0-9]{6})$").matcher(message.getText());
        org.assertj.core.api.Assertions.assertThat(code.find()).isTrue();
        String token = json.readTree(response.getContentAsByteArray()).get("token").asText();
        when(upstream.exchange(eq("http://customers"), eq("/api/internal/clinic-accounts/password-reset/verify-code"),
                eq(HttpMethod.POST), eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.noContent().build());
        reset.perform(post("/api/auth/password-reset/complete").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"token":"%s","code":"%s","password":"NewPass123"}
                            """.formatted(token, code.group(1))))
                .andExpect(status().isNoContent());
        reset.perform(post("/api/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"role":"CUSTOMER","email":"unknown@example.com"}
                            """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.code").doesNotExist());
        verifyNoMoreInteractions(mail);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"SHOP,CUSTOMER", "CUSTOMER,SHOP"})
    void sendsResetCodeWhenTheAccountUsesTheOtherLoginRole(String selectedRole, String registeredRole) throws Exception {
        var mail = mock(org.springframework.mail.javamail.JavaMailSender.class);
        var json = new ObjectMapper();
        var login = new ClinicLogin("", "", "", "", 0, upstream, json, "http://customers",
                "", "https://petclinic.example.com", "support@example.com", "smtp.example.com", "", mail);
        var reset = MockMvcBuilders.standaloneSetup(login).setControllerAdvice(new ApiAdvice()).build();
        String issue = "/api/internal/clinic-accounts/password-reset/issue";
        when(upstream.exchange(eq("http://customers"), eq(issue), eq(HttpMethod.POST),
                eq(MediaType.APPLICATION_JSON_VALUE), any(byte[].class)))
                .thenReturn(ResponseEntity.notFound().build())
                .thenReturn(ResponseEntity.ok("""
                        {"email":"registered@example.com","displayName":"Example Account"}
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        reset.perform(post("/api/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"%s","email":"registered@example.com"}
                                """.formatted(selectedRole)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.code").doesNotExist()).andExpect(jsonPath("$.role").doesNotExist());

        var requests = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(upstream, times(2)).exchange(eq("http://customers"), eq(issue), eq(HttpMethod.POST),
                eq(MediaType.APPLICATION_JSON_VALUE), requests.capture());
        var selected = json.readTree(requests.getAllValues().get(0));
        var alternate = json.readTree(requests.getAllValues().get(1));
        org.assertj.core.api.Assertions.assertThat(selected.path("role").asText()).isEqualTo(selectedRole);
        org.assertj.core.api.Assertions.assertThat(alternate.path("role").asText()).isEqualTo(registeredRole);
        org.assertj.core.api.Assertions.assertThat(alternate.path("tokenHash")).isEqualTo(selected.path("tokenHash"));
        var sent = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        org.assertj.core.api.Assertions.assertThat(sent.getValue().getTo()).containsExactly("registered@example.com");
    }
}
