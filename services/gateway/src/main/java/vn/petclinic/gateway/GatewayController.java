package vn.petclinic.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.http.MediaType;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@RestController
class GatewayController {
    record Pet(long id, String petCode, String name, LocalDate birthDate, long typeId, long ownerId, String breed) {}
    record Owner(long id, String name, String phone, String address) {}
    record Visit(long id, long petId, LocalDate visitDate, String description) {}
    record PetType(long id, String name) {}
    record PetInput(@NotBlank @Size(max = 120) String name, @NotNull @PastOrPresent LocalDate birthDate,
                    @NotNull @Positive Long typeId, @Size(max = 120) String breed) {}
    record NewPet(String name, LocalDate birthDate, long typeId, long ownerId, String breed) {}
    record CustomerContact(String name, String phone) {}
    record DisplayName(@NotBlank @Size(max = 120) String displayName) {}
    record BookingDetails(String ownerName, String contactPhone, String petBreed, String specialty, String petCondition) {}
    record Appointment(long id, long petId, OffsetDateTime startTime, OffsetDateTime endTime, String status,
                       BookingDetails details) {}
    record StatusChange(String status) {}
    record BookingRequest(@NotBlank String branchId, @NotNull @Positive Long vetId,
                          @NotNull OffsetDateTime startTime, BookingDetails details) {}
    record Branch(String id, String name, String address) {}
    record BranchUpdate(@Size(max = 120) String name, @Size(max = 240) String address) {}
    record BranchPet(String id, String name, String address, long petId) {}
    record Booking(long petId, long vetId, OffsetDateTime startTime, BookingDetails details) {}
    record Health(String status) {}
    record CustomerAppointment(long id, OffsetDateTime startTime, OffsetDateTime endTime, String status,
                               BookingDetails details, Branch branch) {
        CustomerAppointment(Appointment appointment, Branch branch) {
            this(appointment.id(), appointment.startTime(), appointment.endTime(), appointment.status(),
                    appointment.details(), branch);
        }
    }
    record PublicPet(String petCode, String name, LocalDate birthDate, long typeId, String breed) {
        PublicPet(Pet pet) { this(pet.petCode(), pet.name(), pet.birthDate(), pet.typeId(), pet.breed()); }
    }
    record PublicVisit(LocalDate visitDate, String description) {}
    record History(List<Visit> visits, boolean available) {}
    record Details(Pet pet, Owner owner, List<Visit> visits, boolean visitsAvailable) {}
    record PublicDetails(PublicPet pet, String ownerName, String species, List<PublicVisit> visits, boolean visitsAvailable) {}

    private static final String BRANCHES = "/api/internal/clinic-branches";
    private static final Pattern PET_CODE = Pattern.compile("PET-[0-9]{6,19}");
    private static final Pattern PROXY_PATH = Pattern.compile("/api/[a-z]+(?:/[a-zA-Z0-9_-]+)*/?");
    private final Upstream upstream;
    private final Map<String, Destination> routes;
    private final Destination customers;
    private final Destination visits;
    private final Destination appointments;
    private final Destination billing;
    private final Destination vets;
    private final ObjectMapper json;

    GatewayController(Upstream upstream, @Value("${clinic.customers-url}") String customers,
                      @Value("${clinic.vets-url}") String vets, @Value("${clinic.visits-url}") String visits,
                      @Value("${clinic.appointments-url}") String appointments,
                      @Value("${clinic.billing-url}") String billing, ObjectMapper json) {
        this.upstream = upstream;
        this.json = json;
        this.customers = new Destination("customers", customers);
        this.visits = new Destination("visits", visits);
        this.appointments = new Destination("appointments", appointments);
        this.billing = new Destination("billing", billing);
        this.vets = new Destination("vets", vets);
        routes = Map.of("owners", this.customers, "pets", this.customers, "visits", this.visits,
                "vets", this.vets, "appointments", this.appointments,
                "prices", this.billing, "invoices", this.billing);
    }

    @RequestMapping(path = {"/api/{resource:owners|pets|vets|visits|appointments|prices|invoices}",
            "/api/{resource:owners|pets|vets|visits|appointments|prices|invoices}/**"},
            method = {RequestMethod.GET, RequestMethod.HEAD, RequestMethod.POST, RequestMethod.PUT,
                    RequestMethod.PATCH, RequestMethod.DELETE})
    ResponseEntity<byte[]> proxy(@PathVariable String resource, HttpServletRequest request) throws IOException {
        var destination = routes.get(resource);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!PROXY_PATH.matcher(path).matches() || path.startsWith("/api/visits/internal/"))
            throw ApiException.missing("Không tìm thấy đường dẫn.");
        if (request.getQueryString() != null) path += "?" + request.getQueryString();
        var method = HttpMethod.valueOf(request.getMethod());
        var target = path;
        var body = request.getInputStream().readAllBytes();
        if (HttpMethod.POST.equals(method) && target.matches("/api/invoices/?(?:\\?.*)?")
                && ClinicSession.current(request) != null) {
            var input = json.readTree(body);
            if (!(input instanceof com.fasterxml.jackson.databind.node.ObjectNode invoice))
                throw ApiException.invalid("Dữ liệu hóa đơn không hợp lệ.");
            var branch = shopBranch(request);
            invoice.put("branchName", branch.name());
            invoice.put("branchAddress", branch.address());
            return write(billing, "/api/invoices", HttpMethod.POST, invoice);
        }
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
        var owner = customers.call(true, () -> upstream.get(customers.base, "/api/owners/" + pet.ownerId(), Owner.class));
        String[] names = owner.name().strip().split("\\s+");
        var types = customers.call(true, () -> upstream.get(customers.base, "/api/pets/types", PetType[].class));
        var species = Arrays.stream(types).filter(type -> type.id() == pet.typeId()).map(PetType::name).findFirst().orElse(null);
        var history = history(pet.id());
        var publicVisits = new java.util.ArrayList<>(history.visits().stream()
                .map(visit -> new PublicVisit(visit.visitDate(), visit.description())).toList());
        boolean available = history.available();
        if (WorkspaceContext.current() == null) {
            try {
                for (var route : branchPets(pet.id())) {
                    var branchHistory = withBranch(route.id(), () -> history(route.petId()));
                    available &= branchHistory.available();
                    // Branch notes can include free-form booking information. Publish only the visit date.
                    for (var visit : branchHistory.visits())
                        publicVisits.add(new PublicVisit(visit.visitDate(), "Đã khám tại cơ sở"));
                }
            } catch (ApiException error) {
                available = false;
            }
        }
        publicVisits.sort(java.util.Comparator.comparing(PublicVisit::visitDate).reversed());
        return new PublicDetails(new PublicPet(pet), names[names.length - 1], species, publicVisits, available);
    }

    @GetMapping("/api/public/workspaces/{workspace}/pets/{code}")
    PublicDetails publicWorkspaceDetails(@PathVariable String workspace, @PathVariable String code,
                                        @RequestParam(required = false) String proof) {
        if (!WorkspaceContext.valid(workspace) || !PET_CODE.matcher(code).matches()
                || !upstream.verifiesPetLink(workspace, code, proof))
            throw ApiException.missing("Không tìm thấy hồ sơ.");
        var response = customers.call(true, () -> upstream.exchange(customers.base,
                "/api/internal/clinic-accounts/workspaces/" + workspace, HttpMethod.GET, null, null));
        if (response.getStatusCode().value() != 204) throw ApiException.missing("Không tìm thấy hồ sơ.");
        WorkspaceContext.enter(workspace);
        try {
            return publicDetails(code);
        } finally {
            WorkspaceContext.clear();
        }
    }

    @GetMapping("/api/customer/pets")
    List<PublicPet> customerPets(HttpServletRequest request) {
        long ownerId = customerOwner(request);
        var pets = customers.call(true, () -> upstream.get(customers.base, "/api/pets?ownerId=" + ownerId, Pet[].class));
        return Arrays.stream(pets).filter(pet -> pet.ownerId() == ownerId).map(PublicPet::new).toList();
    }

    @GetMapping("/api/customer/pet-types")
    PetType[] customerPetTypes(HttpServletRequest request) {
        customerOwner(request);
        return customers.call(true, () -> upstream.get(customers.base, "/api/pets/types", PetType[].class));
    }

    @GetMapping("/api/customer/contact")
    CustomerContact customerContact(HttpServletRequest request) {
        long id = customerOwner(request);
        var owner = customers.call(true, () -> upstream.get(customers.base, "/api/owners/" + id, Owner.class));
        return new CustomerContact(owner.name(), owner.phone());
    }

    @GetMapping("/api/customer/display-name")
    DisplayName customerDisplayName(HttpServletRequest request) {
        String path = "/api/internal/owners/" + customerOwner(request) + "/display-name";
        return customers.call(true, () -> upstream.get(customers.base, path, DisplayName.class));
    }

    @PutMapping("/api/customer/display-name")
    ResponseEntity<byte[]> updateCustomerDisplayName(@Valid @RequestBody DisplayName input,
                                                     HttpServletRequest request) throws IOException {
        return write(customers, "/api/internal/owners/" + customerOwner(request) + "/display-name", HttpMethod.PUT, input);
    }

    @PostMapping("/api/customer/pets")
    ResponseEntity<?> createCustomerPet(@Valid @RequestBody PetInput input, HttpServletRequest request) throws IOException {
        long ownerId = customerOwner(request);
        var result = write(customers, "/api/pets", HttpMethod.POST,
                new NewPet(input.name().strip(), input.birthDate(), input.typeId(), ownerId, input.breed()));
        if (result.getStatusCode().value() != 201) return result;
        return ResponseEntity.status(HttpStatus.CREATED).body(new PublicPet(json.readValue(result.getBody(), Pet.class)));
    }

    @GetMapping(value = "/api/customer/pets/{code}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> customerPetQr(@PathVariable String code, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        var result = customers.call(true, () -> upstream.exchange(customers.base,
                "/api/pets/" + pet.petCode() + "/qr", HttpMethod.GET, null, null));
        return ResponseEntity.status(result.getStatusCode()).contentType(MediaType.IMAGE_PNG)
                .header("Cache-Control", "no-store").body(result.getBody());
    }

    @GetMapping("/api/customer/branches")
    Branch[] customerBranches(HttpServletRequest request) {
        customerOwner(request);
        return customers.call(true, () -> upstream.get(customers.base, BRANCHES, Branch[].class));
    }

    @GetMapping("/api/shop/branch")
    Branch shopBranch(HttpServletRequest request) {
        var path = shopBranchPath(request);
        return customers.call(true, () -> upstream.get(customers.base, path, Branch.class));
    }

    @PutMapping("/api/shop/branch")
    ResponseEntity<byte[]> updateShopBranch(@Valid @RequestBody BranchUpdate input, HttpServletRequest request)
            throws IOException {
        return write(customers, shopBranchPath(request), HttpMethod.PUT, input);
    }

    @GetMapping("/api/customer/pets/{code}/appointments")
    List<CustomerAppointment> customerAppointments(@PathVariable String code, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        var history = new java.util.ArrayList<CustomerAppointment>();
        var local = appointmentsFor(pet.id());
        Branch main = null;
        if (!local.isEmpty()) {
            try {
                main = publishedBranch(WorkspaceContext.MAIN_CLINIC);
            } catch (ApiException error) {
                if (error.status != 404) throw error;
            }
        }
        for (var item : local) history.add(new CustomerAppointment(item, main));
        for (var route : branchPets(pet.id())) {
            var branch = new Branch(route.id(), route.name(), route.address());
            for (var item : withBranch(branch.id(), () -> appointmentsFor(route.petId())))
                history.add(new CustomerAppointment(item, branch));
        }
        history.sort(java.util.Comparator.comparing(CustomerAppointment::startTime));
        return history;
    }

    @GetMapping("/api/customer/vets")
    JsonNode customerVets(@RequestParam(required = false) String branchId, HttpServletRequest request) {
        customerOwner(request);
        Supplier<JsonNode> list = () -> vets.call(true, () -> upstream.get(vets.base, "/api/vets", JsonNode.class));
        return branchId == null ? list.get() : withBranch(publishedBranch(branchId).id(), list);
    }

    @GetMapping("/api/customer/pets/{code}/appointments/available")
    JsonNode customerSlots(@PathVariable String code, @RequestParam @Positive long vetId,
                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                           @RequestParam String branchId, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        var branch = publishedBranch(branchId);
        var route = branchPets(pet.id()).stream().filter(item -> item.id().equals(branch.id())).findFirst();
        String petQuery = WorkspaceContext.MAIN_CLINIC.equals(branch.id()) ? "&petId=" + pet.id()
                : route.map(item -> "&petId=" + item.petId()).orElse("");
        String path = "/api/appointments/available?vetId=" + vetId + "&date=" + date + petQuery;
        return withBranch(branch.id(), () -> {
            vets.call(true, () -> upstream.get(vets.base, "/api/vets/" + vetId, JsonNode.class));
            return appointments.call(true, () -> upstream.get(appointments.base, path, JsonNode.class));
        });
    }

    @PostMapping("/api/customer/pets/{code}/appointments")
    ResponseEntity<byte[]> customerBooking(@PathVariable String code, @Valid @RequestBody BookingRequest input,
                                           HttpServletRequest request) throws IOException {
        var pet = ownedPet(code, request);
        if (!input.startTime().toInstant().isAfter(Instant.now()))
            throw ApiException.invalid("Vui lòng chọn khung giờ chưa qua.");
        var branch = publishedBranch(input.branchId());
        WorkspaceContext.enter(branch.id());
        try {
            vets.call(true, () -> upstream.get(vets.base, "/api/vets/" + input.vetId(), JsonNode.class));
            long bookingPetId = pet.id();
            if (!WorkspaceContext.MAIN_CLINIC.equals(branch.id())) {
                var prepared = customers.call(false, () -> upstream.exchange(customers.base,
                        BRANCHES + "/pets/" + pet.id(), HttpMethod.POST, null, null));
                if (!prepared.getStatusCode().is2xxSuccessful()) return prepared;
                bookingPetId = json.readValue(prepared.getBody(), BranchPet.class).petId();
            }
            return write(appointments, "/api/appointments", HttpMethod.POST,
                    new Booking(bookingPetId, input.vetId(), input.startTime(), input.details()));
        } finally {
            WorkspaceContext.clear();
        }
    }

    @PatchMapping("/api/customer/pets/{code}/appointments/{id}")
    ResponseEntity<byte[]> cancelCustomerBooking(@PathVariable String code, @PathVariable @Positive long id,
                                                 @RequestParam(required = false) String branchId,
                                                 HttpServletRequest request) throws IOException {
        var pet = ownedPet(code, request);
        if (branchId == null || WorkspaceContext.MAIN_CLINIC.equals(branchId)) return cancelOwnedAppointment(pet.id(), id);
        var route = branchPets(pet.id()).stream().filter(item -> item.id().equals(branchId)).findFirst()
                .orElseThrow(() -> ApiException.missing("Không tìm thấy lịch hẹn của thú cưng này."));
        WorkspaceContext.enter(route.id());
        try {
            return cancelOwnedAppointment(route.petId(), id);
        } finally {
            WorkspaceContext.clear();
        }
    }

    private ResponseEntity<byte[]> cancelOwnedAppointment(long petId, long id) throws IOException {
        if (appointmentsFor(petId).stream().noneMatch(item -> item.id() == id)) {
            throw ApiException.missing("Không tìm thấy lịch hẹn của thú cưng này.");
        }
        return write(appointments, "/api/appointments/" + id, HttpMethod.PATCH, new StatusChange("CANCELLED"));
    }

    record CustomerInvoice(JsonNode invoice, Branch branch) {}

    @GetMapping("/api/customer/branches/{branchId}/prices")
    JsonNode customerPrices(@PathVariable String branchId, HttpServletRequest request) {
        customerOwner(request);
        var branch = publishedBranch(branchId);
        return withBranch(branch.id(), () -> billing.call(true, () -> upstream.get(billing.base, "/api/prices", JsonNode.class)));
    }

    @GetMapping("/api/customer/pets/{code}/invoices")
    List<CustomerInvoice> customerInvoices(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        var result = new java.util.ArrayList<CustomerInvoice>();
        Branch main;
        try {
            main = customers.call(true, () -> upstream.get(customers.base, BRANCHES + "/main", Branch.class));
        } catch (ApiException error) {
            if (error.status != 404) throw error;
            main = null;
        }
        addCustomerInvoices(result, pet.id(), main, date);
        for (var route : branchPets(pet.id())) {
            var branch = new Branch(route.id(), route.name(), route.address());
            withBranch(route.id(), () -> {
                addCustomerInvoices(result, route.petId(), branch, date);
                return null;
            });
        }
        result.sort(java.util.Comparator.comparing((CustomerInvoice row) ->
                Instant.parse(row.invoice().path("createdAt").asText())).reversed());
        return result;
    }

    private void addCustomerInvoices(List<CustomerInvoice> result, long petId, Branch branch, LocalDate date) {
        var rows = billing.call(true, () -> upstream.get(billing.base,
                "/api/invoices?petId=" + petId + "&date=" + date, JsonNode.class));
        for (var row : rows) result.add(new CustomerInvoice(row, branch));
    }

    @GetMapping("/api/customer/pets/{code}/invoices/{id}")
    JsonNode customerInvoice(@PathVariable String code, @PathVariable @Positive long id,
                             @RequestParam(required = false) String branchId, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        return withCustomerBilling(pet.id(), branchId, mapped -> invoiceForPet(id, mapped));
    }

    @GetMapping(value = "/api/customer/pets/{code}/invoices/{id}/payment-qr", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> customerPaymentQr(@PathVariable String code, @PathVariable @Positive long id,
                                            @RequestParam(required = false) String branchId, HttpServletRequest request) {
        var pet = ownedPet(code, request);
        return withCustomerBilling(pet.id(), branchId, mapped -> {
            var invoice = invoiceForPet(id, mapped);
            if (!invoice.path("paid").isBoolean() || invoice.path("paid").booleanValue())
                throw ApiException.missing("Hóa đơn không còn chờ thanh toán.");
            return paymentQr();
        });
    }

    private JsonNode invoiceForPet(long id, long petId) {
        return billing.call(true, () -> upstream.get(billing.base,
                "/api/invoices/" + id + "/for-pet/" + petId, JsonNode.class));
    }

    private <T> T withCustomerBilling(long petId, String branchId, java.util.function.LongFunction<T> read) {
        if (branchId == null || WorkspaceContext.MAIN_CLINIC.equals(branchId)) return read.apply(petId);
        var route = branchPets(petId).stream().filter(item -> item.id().equals(branchId)).findFirst()
                .orElseThrow(() -> ApiException.missing("Không tìm thấy hóa đơn."));
        return withBranch(route.id(), () -> read.apply(route.petId()));
    }

    @GetMapping("/api/shop/payment-qr")
    ResponseEntity<byte[]> paymentQr() {
        return billing.call(true, () -> upstream.exchange(billing.base, "/api/internal/payment-qr", HttpMethod.GET, null, null));
    }

    @PutMapping(value = "/api/shop/payment-qr", consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
    ResponseEntity<byte[]> updatePaymentQr(HttpServletRequest request) throws IOException {
        var session = ClinicSession.current(request);
        if (session == null || session.role() != ClinicRole.SHOP)
            throw new ApiException(403, "FORBIDDEN", "Chỉ quản trị hoặc shop được đổi mã QR thanh toán.");
        byte[] image = request.getInputStream().readNBytes(512 * 1024 + 1);
        if (image.length > 512 * 1024) throw ApiException.invalid("Ảnh QR tối đa 512 KB.");
        return billing.call(false, () -> upstream.exchange(billing.base, "/api/internal/payment-qr",
                HttpMethod.PUT, request.getContentType(), image));
    }

    @GetMapping("/api/system/health/{cloud}")
    Health cloudHealth(@PathVariable String cloud) {
        try {
            return switch (cloud) {
                case "aws" -> serviceHealth(customers) && serviceHealth(billing) ? new Health("UP") : new Health("DOWN");
                case "gcp" -> {
                    var vetList = upstream.get(vets.base, "/api/vets", JsonNode.class);
                    var visitList = upstream.get(visits.base, "/api/visits?petId=1", JsonNode.class);
                    var appointmentList = upstream.get(appointments.base,
                            "/api/appointments?petId=1", JsonNode.class);
                    yield new Health(vetList.isArray() && visitList.isArray() && appointmentList.isArray() ? "UP" : "DOWN");
                }
                default -> throw ApiException.missing("Không tìm thấy nền tảng.");
            };
        } catch (ApiException error) {
            if (error.status == 404) throw error;
            return new Health("DOWN");
        }
    }

    private boolean serviceHealth(Destination service) {
        return "UP".equals(upstream.get(service.base, "/actuator/health", Health.class).status());
    }

    private Branch publishedBranch(String id) {
        if (!WorkspaceContext.valid(id)) throw ApiException.missing("Không tìm thấy cơ sở.");
        return customers.call(true, () -> upstream.get(customers.base, BRANCHES + "/" + id, Branch.class));
    }

    private List<BranchPet> branchPets(long petId) {
        return Arrays.asList(customers.call(true,
                () -> upstream.get(customers.base, BRANCHES + "/pets/" + petId, BranchPet[].class)));
    }

    private static String shopBranchPath(HttpServletRequest request) {
        var identity = ClinicSession.current(request);
        if (identity == null || identity.role() != ClinicRole.SHOP || !WorkspaceContext.valid(identity.workspaceKey()))
            throw new ApiException(403, "FORBIDDEN", "Cần tài khoản shop để quản lý cơ sở.");
        return BRANCHES + (WorkspaceContext.MAIN_CLINIC.equals(identity.workspaceKey()) ? "/main" : "/current");
    }

    private static <T> T withBranch(String id, Supplier<T> action) {
        WorkspaceContext.enter(id);
        try {
            return action.get();
        } finally {
            WorkspaceContext.clear();
        }
    }

    private List<Appointment> appointmentsFor(long petId) {
        var items = appointments.call(true, () -> upstream.get(appointments.base,
                "/api/appointments?petId=" + petId, Appointment[].class));
        return Arrays.stream(items).filter(item -> item.petId() == petId).toList();
    }

    private ResponseEntity<byte[]> write(Destination service, String path, HttpMethod method, Object body) throws IOException {
        var payload = json.writeValueAsBytes(body);
        return service.call(false, () -> upstream.exchange(service.base, path, method, MediaType.APPLICATION_JSON_VALUE, payload));
    }

    private Pet ownedPet(String code, HttpServletRequest request) {
        long ownerId = customerOwner(request);
        var pet = findPet(code);
        if (pet.ownerId() != ownerId) throw ApiException.missing("Không tìm thấy thú cưng trong tài khoản.");
        return pet;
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
    @GetMapping("/shop-pet/{workspace:[a-f0-9]{32}}/{code:PET-[0-9]{6,19}}")
    ResponseEntity<Void> workspacePet(@PathVariable String workspace, @PathVariable String code, @RequestParam String proof) {
        if (!proof.matches("[a-f0-9]{64}")) throw ApiException.missing("Không tìm thấy hồ sơ.");
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/pet.html?code=" + code + "&workspace=" + workspace + "&proof=" + proof)).build();
    }

    @GetMapping("/pet/{code:PET-[0-9]{6,19}}")
    ResponseEntity<Void> qr(@PathVariable String code) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/pet.html?code=" + code)).build();
    }
}
