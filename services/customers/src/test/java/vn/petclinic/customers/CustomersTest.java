package vn.petclinic.customers;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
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
}
