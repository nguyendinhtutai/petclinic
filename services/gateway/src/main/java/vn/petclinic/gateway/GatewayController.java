package vn.petclinic.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@RestController
class GatewayController {
    record Pet(long id, String petCode, String name, LocalDate birthDate, long typeId, long ownerId) {}
    record Owner(long id, String name, String phone, String address) {}
    record Visit(long id, long petId, LocalDate visitDate, String description) {}
    record Appointment(long petId, OffsetDateTime startTime, OffsetDateTime endTime, String status) {}
    record CustomerAppointment(OffsetDateTime startTime, OffsetDateTime endTime, String status) {
        CustomerAppointment(Appointment appointment) {
            this(appointment.startTime(), appointment.endTime(), appointment.status());
        }
    }
    record PublicPet(String petCode, String name, LocalDate birthDate, long typeId) {
        PublicPet(Pet pet) { this(pet.petCode(), pet.name(), pet.birthDate(), pet.typeId()); }
    }
    record PublicVisit(LocalDate visitDate, String description) {}
    record History(List<Visit> visits, boolean available) {}
    record Details(Pet pet, Owner owner, List<Visit> visits, boolean visitsAvailable) {}
    record PublicDetails(PublicPet pet, List<PublicVisit> visits, boolean visitsAvailable) {}

    private static final Pattern PET_CODE = Pattern.compile("PET-[0-9]{6,19}");
    private static final Pattern PROXY_PATH = Pattern.compile("/api/[a-z]+(?:/[a-zA-Z0-9_-]+)*/?");
    private final Upstream upstream;
    private final Map<String, Destination> routes;
    private final Destination customers;
    private final Destination visits;
    private final Destination appointments;

    GatewayController(Upstream upstream, @Value("${clinic.customers-url}") String customers,
                      @Value("${clinic.vets-url}") String vets, @Value("${clinic.visits-url}") String visits,
                      @Value("${clinic.appointments-url}") String appointments,
                      @Value("${clinic.billing-url}") String billing) {
        this.upstream = upstream;
        this.customers = new Destination("customers", customers);
        this.visits = new Destination("visits", visits);
        this.appointments = new Destination("appointments", appointments);
        var billingDestination = new Destination("billing", billing);
        routes = Map.of("owners", this.customers, "pets", this.customers, "visits", this.visits,
                "vets", new Destination("vets", vets), "appointments", this.appointments,
                "prices", billingDestination, "invoices", billingDestination);
    }

    @RequestMapping(path = {"/api/{resource:owners|pets|vets|visits|appointments|prices|invoices}",
            "/api/{resource:owners|pets|vets|visits|appointments|prices|invoices}/**"},
            method = {RequestMethod.GET, RequestMethod.HEAD, RequestMethod.POST, RequestMethod.PUT,
                    RequestMethod.PATCH, RequestMethod.DELETE})
    ResponseEntity<byte[]> proxy(@PathVariable String resource, HttpServletRequest request) throws IOException {
        var destination = routes.get(resource);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!PROXY_PATH.matcher(path).matches()) throw ApiException.missing("Không tìm thấy đường dẫn.");
        if (request.getQueryString() != null) path += "?" + request.getQueryString();
        var method = HttpMethod.valueOf(request.getMethod());
        var target = path;
        var body = request.getInputStream().readAllBytes();
        var result = destination.call(HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method),
                () -> upstream.exchange(destination.base, target, method, request.getContentType(), body));
        return ResponseEntity.status(result.getStatusCode()).headers(result.getHeaders())
                .header("Cache-Control", "no-store").body(result.getBody());
    }

    @GetMapping("/api/pet-details/{code}")
    Details details(@PathVariable String code) {
        var pet = findPet(code);
        var owner = customers.call(true, () -> upstream.get(customers.base, "/api/owners/" + pet.ownerId(), Owner.class));
        var history = history(pet.id());
        return new Details(pet, owner, history.visits(), history.available());
    }

    @GetMapping("/api/public/pets/{code}")
    PublicDetails publicDetails(@PathVariable String code) {
        var pet = findPet(code);
        var history = history(pet.id());
        var publicVisits = history.visits().stream().map(visit -> new PublicVisit(visit.visitDate(), visit.description())).toList();
        return new PublicDetails(new PublicPet(pet), publicVisits, history.available());
    }

    @GetMapping("/api/customer/pets")
    List<PublicPet> customerPets(HttpServletRequest request) {
        long ownerId = customerOwner(request);
        var pets = customers.call(true, () -> upstream.get(customers.base, "/api/pets?ownerId=" + ownerId, Pet[].class));
        return Arrays.stream(pets).filter(pet -> pet.ownerId() == ownerId).map(PublicPet::new).toList();
    }

    @GetMapping("/api/customer/pets/{code}/appointments")
    List<CustomerAppointment> customerAppointments(@PathVariable String code, HttpServletRequest request) {
        long ownerId = customerOwner(request);
        var pet = findPet(code);
        if (pet.ownerId() != ownerId) throw ApiException.missing("Không tìm thấy thú cưng trong tài khoản.");
        var items = appointments.call(true, () -> upstream.get(appointments.base,
                "/api/appointments?petId=" + pet.id(), Appointment[].class));
        return Arrays.stream(items).filter(item -> item.petId() == pet.id()).map(CustomerAppointment::new).toList();
    }

    private long customerOwner(HttpServletRequest request) {
        var identity = ClinicSession.current(request);
        if (identity == null || identity.role() != ClinicRole.CUSTOMER)
            throw new ApiException(403, "FORBIDDEN", "Cần tài khoản người dùng để xem thông tin này.");
        return identity.ownerId();
    }

    private Pet findPet(String code) {
        if (!PET_CODE.matcher(code).matches()) throw ApiException.missing("Không tìm thấy mã thú cưng.");
        return customers.call(true, () -> upstream.get(customers.base, "/api/pets/code/" + code, Pet.class));
    }

    private History history(long petId) {
        try {
            var values = visits.call(true, () -> upstream.get(visits.base, "/api/visits?petId=" + petId, Visit[].class));
            return new History(Arrays.asList(values), true);
        } catch (ApiException error) {
            return new History(List.of(), false);
        }
    }

    private static boolean temporary(Throwable error) {
        return error instanceof ApiException api && (api.status == 503 || api.status == 504);
    }

    private static class Destination {
        private final String base;
        private final CircuitBreaker breaker;
        private final Retry retry;

        Destination(String name, String base) {
            this.base = base.strip().replaceFirst("/+$", "");
            breaker = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                    .slidingWindowSize(10).minimumNumberOfCalls(5).failureRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofSeconds(15))
                    .recordException(GatewayController::temporary).build());
            retry = Retry.of(name, RetryConfig.custom().maxAttempts(3).waitDuration(Duration.ofMillis(100))
                    .retryOnException(GatewayController::temporary).build());
        }

        <T> T call(boolean canRetry, Supplier<T> operation) {
            try {
                return breaker.executeSupplier(canRetry ? Retry.decorateSupplier(retry, operation) : operation);
            } catch (CallNotPermittedException error) {
                throw new ApiException(503, "UPSTREAM_UNAVAILABLE", "Dịch vụ liên quan tạm ngừng nhận yêu cầu.");
            }
        }
    }
}

@Controller
class PublicPage {
    @GetMapping("/pet/{code:PET-[0-9]{6,19}}")
    ResponseEntity<Void> qr(@PathVariable String code) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/pet.html?code=" + code)).build();
    }
}
