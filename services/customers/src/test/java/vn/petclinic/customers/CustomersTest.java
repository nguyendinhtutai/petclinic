package vn.petclinic.customers;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"SERVER_PORT=0", "API_KEY=CHANGE_ME", "PUBLIC_DOMAIN=demo.example.com",
        "DB_HOST=localhost", "DB_PORT=5432", "DB_NAME=customers", "DB_USER=test", "DB_PASSWORD=CHANGE_ME", "DB_SSLMODE=disable"})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class CustomersTest {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DB::getJdbcUrl);
        properties.add("spring.datasource.username", DB::getUsername);
        properties.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate database;

    @Test
    void findsSeedAndReportsMissingAndUnauthorized() throws Exception {
        mvc.perform(get("/api/pets/id/1").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.petCode").value("PET-000001"));
        mvc.perform(get("/api/pets/code/PET-000001").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Mít"));
        mvc.perform(get("/api/pets/code/PET-999999").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"));
        mvc.perform(get("/api/pets/id/1")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void storesDisplayNameSeparatelyFromOwnerName() throws Exception {
        var owner = mvc.perform(post("/api/owners").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"name":"Owner name","phone":"0900000049","address":"Ha Noi"}
                            """)).andExpect(status().isCreated()).andReturn();
        long id = json.readTree(owner.getResponse().getContentAsString()).path("id").asLong();
        String path = "/api/internal/owners/" + id + "/display-name";
        mvc.perform(get(path).header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Owner name"));
        mvc.perform(put(path).header("X-API-Key", "CHANGE_ME").contentType("application/json")
                        .content("{\"displayName\":\"  New display name  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("New display name"));
        mvc.perform(get(path).header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("New display name"));
        mvc.perform(get("/api/owners/" + id).header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Owner name"));
    }

    @Test
    void storesShopContactAndAssignsWorkspace() throws Exception {
        mvc.perform(post("/api/internal/clinic-accounts/SHOP").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"username":"newshop","passwordHash":"password-hash","displayName":"New Shop",
                             "email":"newshop@example.com","phone":"0900000001"}
                            """))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/internal/clinic-accounts/by-email").param("role", "SHOP")
                        .param("email", "newshop@example.com").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phone").value("0900000001"))
                .andExpect(jsonPath("$.workspaceKey").isNotEmpty());
    }

    @Test
    void createsTwentyDistinctCodesConcurrently() throws Exception {
        var pool = Executors.newFixedThreadPool(20);
        try {
            var tasks = IntStream.range(0, 20).mapToObj(i -> (Callable<String>) () -> {
                var response = mvc.perform(post("/api/pets").header("X-API-Key", "CHANGE_ME")
                                .contentType("application/json").content("""
                                    {"name":"Bé %d","birthDate":"2023-06-01","typeId":1,"ownerId":1}
                                    """.formatted(i)))
                        .andExpect(status().isCreated()).andReturn().getResponse();
                return json.readTree(response.getContentAsByteArray()).get("petCode").asText();
            }).toList();
            var results = pool.invokeAll(tasks);
            var codes = new java.util.ArrayList<String>();
            for (var result : results) codes.add(result.get());
            assertThat(codes).doesNotHaveDuplicates().allMatch(code -> code.matches("PET-[0-9]{6,}"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void createsGoogleAccountsAndRequiresProfileForFirstSignIn() throws Exception {
        var incomplete = """
                {"subject":"google-subject-1","email":"first@gmail.com"}
                """;
        mvc.perform(post("/api/internal/clinic-accounts/google/sign-in").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(incomplete))
                .andExpect(status().is(428)).andExpect(jsonPath("$.error").value("PROFILE_REQUIRED"));

        var profile = """
                {"subject":"google-subject-1","email":"first@gmail.com","displayName":"Google Customer",
                 "phone":"0900000000","address":"Hà Nội"}
                """;
        var created = mvc.perform(post("/api/internal/clinic-accounts/google/sign-in").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(profile))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("first@gmail.com"))
                .andExpect(jsonPath("$.ownerId").isNumber()).andReturn();
        String username = json.readTree(created.getResponse().getContentAsByteArray()).get("username").asText();

        mvc.perform(post("/api/internal/clinic-accounts/google/sign-in").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(incomplete))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(username));
    }

    @Test
    void linksGoogleToLegacyCustomerWithoutReplacingTheirPassword() throws Exception {
        long ownerId = database.queryForObject(
                "INSERT INTO owners (name, phone, address) VALUES (?, ?, ?) RETURNING id",
                Long.class, "Legacy Customer", "0900000002", "Hà Nội");
        database.update("""
                INSERT INTO clinic_accounts (role, username, password_hash, display_name, owner_id, approved)
                VALUES ('CUSTOMER', 'legacycustomer', 'old-hash', 'Legacy Customer', ?, true)
                """, ownerId);

        mvc.perform(post("/api/internal/clinic-accounts/google/link").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"username":"legacycustomer","passwordHash":"replacement-hash","ownerId":%d,
                             "email":"legacy@gmail.com","subject":"legacy-google-subject",
                             "displayName":"Legacy Customer"}
                            """.formatted(ownerId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("legacy@gmail.com"))
                .andExpect(jsonPath("$.googleSubject").value("legacy-google-subject"))
                .andExpect(jsonPath("$.passwordHash").value("old-hash"));
    }

    @Test
    void passwordResetTokensExpireAndCanOnlyBeUsedOnce() throws Exception {
        mvc.perform(post("/api/internal/clinic-accounts/CUSTOMER").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"username":"resetuser","passwordHash":"old-hash","displayName":"Reset User",
                             "email":"reset@gmail.com","phone":"0900000001","address":"Hà Nội"}
                            """))
                .andExpect(status().isCreated());

        String tokenHash = "a".repeat(64);
        mvc.perform(post("/api/internal/clinic-accounts/password-reset/issue").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"email":"reset@gmail.com","tokenHash":"%s"}
                            """.formatted(tokenHash)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("reset@gmail.com"));

        var completion = """
                {"tokenHash":"%s","passwordHash":"new-hash"}
                """.formatted(tokenHash);
        mvc.perform(post("/api/internal/clinic-accounts/password-reset/complete").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/internal/clinic-accounts/CUSTOMER/resetuser").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passwordHash").value("new-hash"));
        mvc.perform(post("/api/internal/clinic-accounts/password-reset/complete").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion))
                .andExpect(status().isBadRequest());
    }

    @Test
    void updatesShopNameWithoutPublishingOrChangingAnotherShop() throws Exception {
        for (String username : new String[]{"rename-shop", "other-shop"}) {
            mvc.perform(post("/api/internal/clinic-accounts/SHOP").header("X-API-Key", "CHANGE_ME")
                            .contentType("application/json").content("""
                                {"username":"%s","passwordHash":"shop-hash","displayName":"Original Shop",
                                 "email":"%s@example.com","phone":"0900000042"}
                                """.formatted(username, username)))
                    .andExpect(status().isCreated());
        }
        String workspace = database.queryForObject(
                "SELECT workspace_key FROM clinic_accounts WHERE role = 'SHOP' AND username = 'rename-shop'",
                String.class);
        String branch = "/api/internal/clinic-branches/current";
        String workspaceKey = WorkspaceContext.key("CHANGE_ME".getBytes(java.nio.charset.StandardCharsets.UTF_8), workspace);
        mvc.perform(put(branch).header("X-API-Key", workspaceKey).header(WorkspaceContext.HEADER, workspace)
                        .contentType("application/json").content("{\"name\":\"  Updated Shop  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated Shop"))
                .andExpect(jsonPath("$.address").isEmpty());
        mvc.perform(put(branch).header("X-API-Key", workspaceKey).header(WorkspaceContext.HEADER, workspace)
                        .contentType("application/json").content("{\"address\":\"123 Clinic Street\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated Shop"));
        mvc.perform(put(branch).header("X-API-Key", workspaceKey).header(WorkspaceContext.HEADER, workspace)
                        .contentType("application/json").content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/internal/clinic-branches/" + workspace).header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated Shop"))
                .andExpect(jsonPath("$.address").value("123 Clinic Street"));
        assertThat(database.queryForObject(
                "SELECT display_name FROM clinic_accounts WHERE role = 'SHOP' AND username = 'other-shop'",
                String.class)).isEqualTo("Original Shop");
    }

    @Test
    void shopGoogleLinkAndPasswordRecoveryPreserveTheWorkspace() throws Exception {
        String accounts = "/api/internal/clinic-accounts";
        String email = "shop-recovery@gmail.com";
        mvc.perform(post(accounts + "/SHOP").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"username":"shoprecovery","passwordHash":"shop-old","displayName":"Recovery Shop",
                             "email":"shop-recovery@gmail.com","phone":"0900000042"}
                            """)).andExpect(status().isCreated());

        String workspace = database.queryForObject(
                "SELECT workspace_key FROM clinic_accounts WHERE role = 'SHOP' AND username = 'shoprecovery'",
                String.class);
        String google = """
                {"role":"SHOP","subject":"shop-google-subject","email":"shop-recovery@gmail.com"}
                """;
        mvc.perform(post(accounts + "/google/sign-in").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(google))
                .andExpect(status().is(428));
        String link = """
                {"role":"SHOP","username":"shoprecovery","passwordHash":"%s",
                 "email":"shop-recovery@gmail.com","subject":"shop-google-subject","displayName":"Recovery Shop"}
                """;
        mvc.perform(post(accounts + "/google/link").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(link.formatted("wrong")))
                .andExpect(status().isConflict());
        mvc.perform(post(accounts + "/google/link").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(link.formatted("shop-old")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workspaceKey").value(workspace));
        mvc.perform(post(accounts + "/google/sign-in").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(google))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workspaceKey").value(workspace));

        String token = "c".repeat(64);
        String issue = """
                {"role":"%s","email":"%s","tokenHash":"%s"}
                """;
        mvc.perform(post(accounts + "/password-reset/issue").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(issue.formatted("CUSTOMER", email, token)))
                .andExpect(status().isNotFound());
        mvc.perform(post(accounts + "/password-reset/issue").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(issue.formatted("SHOP", email, token)))
                .andExpect(status().isOk());
        String complete = """
                {"tokenHash":"%s","passwordHash":"shop-new"}
                """.formatted(token);
        mvc.perform(post(accounts + "/password-reset/complete").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(complete))
                .andExpect(status().isNoContent());
        mvc.perform(post(accounts + "/password-reset/complete").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(complete))
                .andExpect(status().isBadRequest());
        mvc.perform(get(accounts + "/SHOP/shoprecovery").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passwordHash").value("shop-new"))
                .andExpect(jsonPath("$.workspaceKey").value(workspace));
    }


    @Test
    void emailedCodesRequireVerificationAndStopAfterFiveWrongAttempts() throws Exception {
        String accounts = "/api/internal/clinic-accounts";
        String email = "reset-code-shop@example.com";
        mvc.perform(post(accounts + "/SHOP").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content("""
                            {"username":"codeshop","passwordHash":"old","displayName":"Code Shop",
                             "email":"reset-code-shop@example.com","phone":"0900000043"}
                            """)).andExpect(status().isCreated());
        String code = "a".repeat(64);
        String wrong = "b".repeat(64);
        String exhausted = "d".repeat(64);
        String fresh = "e".repeat(64);
        String expired = "f".repeat(64);
        for (String token : java.util.List.of(exhausted, fresh, expired)) {
            mvc.perform(post(accounts + "/password-reset/issue").header("X-API-Key", "CHANGE_ME")
                            .contentType("application/json").content("""
                                {"role":"SHOP","email":"%s","tokenHash":"%s","codeHash":"%s"}
                                """.formatted(email, token, code)))
                    .andExpect(status().isOk());
        }

        String completion = """
                {"tokenHash":"%s","passwordHash":"new","codeHash":"%s"}
                """;
        mvc.perform(post(accounts + "/password-reset/complete").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion.formatted(exhausted, code)))
                .andExpect(status().isBadRequest());
        for (int i = 0; i < 5; i++) {
            mvc.perform(post(accounts + "/password-reset/verify-code").header("X-API-Key", "CHANGE_ME")
                            .contentType("application/json").content(completion.formatted(exhausted, wrong)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(accounts + "/password-reset/verify-code").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion.formatted(exhausted, code)))
                .andExpect(status().isBadRequest());
        database.update("UPDATE clinic_password_reset_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                expired);
        mvc.perform(post(accounts + "/password-reset/verify-code").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion.formatted(expired, code)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(accounts + "/password-reset/verify-code").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion.formatted(fresh, code)))
                .andExpect(status().isNoContent());
        mvc.perform(post(accounts + "/password-reset/verify-code").header("X-API-Key", "CHANGE_ME")
                        .contentType("application/json").content(completion.formatted(fresh, code)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(accounts + "/SHOP/codeshop").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.passwordHash").value("new"));
    }
}
