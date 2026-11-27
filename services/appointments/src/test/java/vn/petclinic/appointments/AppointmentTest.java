package vn.petclinic.appointments;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"SERVER_PORT=0", "API_KEY=CHANGE_ME", "CUSTOMERS_URL=http://customers",
        "VETS_URL=http://vets", "DB_HOST=localhost", "DB_PORT=5432", "DB_NAME=appointments",
        "DB_USER=test", "DB_PASSWORD=CHANGE_ME", "DB_SSLMODE=disable"})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AppointmentTest {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DB::getJdbcUrl);
        properties.add("spring.datasource.username", DB::getUsername);
        properties.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @MockitoBean Upstream upstream;

    @Test
    void handlesBothConflictsAndCanReuseCancelledSlot() throws Exception {
        var created = mvc.perform(booking(1, 1, "08:00")).andExpect(status().isCreated())
                .andReturn().getResponse();
        long id = json.readTree(created.getContentAsByteArray()).get("id").asLong();
        mvc.perform(booking(2, 1, "08:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Bác sĩ đã có lịch trong khung giờ này."));
        mvc.perform(booking(1, 2, "08:00")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Thú cưng đã có lịch trong khung giờ này."));
        mvc.perform(patch("/api/appointments/{id}", id).header("X-API-Key", "CHANGE_ME")
                .contentType("application/json").content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        mvc.perform(get("/api/appointments").header("X-API-Key", "CHANGE_ME")
                .param("date", "2031-02-03").param("vetId", "1").param("status", "CONFIRMED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/api/appointments").header("X-API-Key", "CHANGE_ME"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/appointments/{id}", id).header("X-API-Key", "CHANGE_ME")
                .contentType("application/json").content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(booking(1, 1, "08:00")).andExpect(status().isCreated());
        mvc.perform(get("/api/appointments/available").header("X-API-Key", "CHANGE_ME")
                .param("vetId", "1").param("date", "2031-02-03"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].available").value(false));
    }

    @Test
    void storesContactAndServiceAndRequiresSurgicalSpecialty() throws Exception {
        org.mockito.Mockito.when(upstream.get("http://vets", "/api/vets/1", JsonNode.class))
                .thenReturn(json.readTree("{\"specialties\":[\"Nội khoa\"]}"));
        org.mockito.Mockito.when(upstream.get("http://vets", "/api/vets/2", JsonNode.class))
                .thenReturn(json.readTree("{\"specialties\":[\"Ngoại khoa\"]}"));
        var data = json.readTree("""
                {"petId":3,"vetId":1,"startTime":"2031-02-04T13:00:00+07:00","details":{
                "ownerName":"Khách thử","contactPhone":"0900000042","petBreed":"Mèo ta",
                "specialty":"Phẫu thuật","petCondition":"Cần tư vấn trước phẫu thuật"}}
                """);
        mvc.perform(post("/api/appointments").header("X-API-Key", "CHANGE_ME")
                .contentType("application/json").content(data.toString())).andExpect(status().isBadRequest());
        ((com.fasterxml.jackson.databind.node.ObjectNode) data).put("vetId", 2);
        mvc.perform(post("/api/appointments").header("X-API-Key", "CHANGE_ME")
                .contentType("application/json").content(data.toString())).andExpect(status().isCreated())
                .andExpect(jsonPath("$.details.specialty").value("Phẫu thuật"));
        mvc.perform(get("/api/appointments").header("X-API-Key", "CHANGE_ME").param("date", "2031-02-04"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].details.contactPhone").value("0900000042"))
                .andExpect(jsonPath("$[0].details.petCondition").value("Cần tư vấn trước phẫu thuật"));
    }

    @Test
    void onlyOneConcurrentBookingWins() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            var ready = new CountDownLatch(2);
            Callable<Integer> request = () -> {
                ready.countDown();
                ready.await();
                return mvc.perform(booking(4, 4, "10:00")).andReturn().getResponse().getStatus();
            };
            var results = executor.invokeAll(List.of(request, request));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(201, 409);
        } finally {
            executor.shutdownNow();
        }
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder booking(long pet, long vet, String time) {
        return post("/api/appointments").header("X-API-Key", "CHANGE_ME").contentType("application/json")
                .content("""
                    {"petId":%d,"vetId":%d,"startTime":"2031-02-03T%s:00+07:00"}
                    """.formatted(pet, vet, time));
    }
}
