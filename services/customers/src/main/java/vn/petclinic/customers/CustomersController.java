package vn.petclinic.customers;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class CustomersController {
    record OwnerInput(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 32) String phone,
                      @NotBlank @Size(max = 240) String address) {}
    record OwnerView(long id, String name, String phone, String address) {
        OwnerView(Owner owner) { this(owner.id, owner.name, owner.phone, owner.address); }
    }
    record PetInput(@NotBlank @Size(max = 120) String name, @NotNull @PastOrPresent LocalDate birthDate,
                    @NotNull @Positive Long typeId, @NotNull @Positive Long ownerId, @Size(max = 120) String breed) {}
    record PetView(long id, String petCode, String name, LocalDate birthDate, long typeId, long ownerId, String breed) {
        PetView(Pet pet) { this(pet.id, pet.petCode, pet.name, pet.birthDate, pet.typeId, pet.ownerId, pet.breed); }
    }
    record TypeView(long id, String name) {}
    record DisplayName(@NotBlank @Size(max = 120) String displayName) {}

    private final Owners owners;
    private final Pets pets;
    private final PetTypes types;
    private final PetCodeService codes;
    private final org.springframework.jdbc.core.JdbcTemplate database;
    private final String domain;
    private final byte[] secret;

    CustomersController(Owners owners, Pets pets, PetTypes types, PetCodeService codes,
                        org.springframework.jdbc.core.JdbcTemplate database,
                        @Value("${clinic.public-domain}") String domain, @Value("${clinic.api-key}") String key) {
        this.owners = owners;
        this.pets = pets;
        this.types = types;
        this.codes = codes;
        this.database = database;
        this.domain = domain;
        this.secret = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @GetMapping("/owners")
    List<OwnerView> owners(@RequestParam(defaultValue = "") String q) {
        String term = q.strip();
        return owners.findByNameContainingIgnoreCaseOrPhoneContainingOrderById(term, term)
                .stream().map(OwnerView::new).toList();
    }

    @GetMapping("/owners/{id}")
    OwnerView owner(@PathVariable @Positive long id) {
        return new OwnerView(requireOwner(id));
    }

    @GetMapping("/internal/owners/{id}/display-name")
    DisplayName displayName(@PathVariable @Positive long id) {
        return database.query("""
                SELECT COALESCE(display_name, name) FROM owners WHERE id = ?
                """, (row, index) -> new DisplayName(row.getString(1)), id).stream().findFirst()
                .orElseThrow(() -> ApiException.missing("Không tìm thấy chủ nuôi."));
    }

    @PutMapping("/internal/owners/{id}/display-name")
    DisplayName updateDisplayName(@PathVariable @Positive long id, @Valid @RequestBody DisplayName input) {
        String name = input.displayName().strip();
        if (database.update("UPDATE owners SET display_name = ? WHERE id = ?", name, id) == 0)
            throw ApiException.missing("Không tìm thấy chủ nuôi.");
        return new DisplayName(name);
    }

    @PostMapping("/owners")
    @ResponseStatus(HttpStatus.CREATED)
    OwnerView createOwner(@Valid @RequestBody OwnerInput input) {
        return writeOwner(new Owner(), input);
    }

    @PutMapping("/owners/{id}")
    OwnerView updateOwner(@PathVariable @Positive long id, @Valid @RequestBody OwnerInput input) {
        return writeOwner(requireOwner(id), input);
    }

    @DeleteMapping("/owners/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOwner(@PathVariable @Positive long id) {
        try {
            owners.delete(requireOwner(id));
        } catch (DataIntegrityViolationException error) {
            throw ApiException.invalid("Chủ nuôi vẫn còn thú cưng.");
        }
    }

    @GetMapping("/pets")
    List<PetView> pets(@RequestParam(required = false) @Positive Long ownerId) {
        List<Pet> result = ownerId == null ? pets.findAll(Sort.by("id")) : pets.findByOwnerIdOrderById(ownerId);
        return result.stream().map(PetView::new).toList();
    }

    @GetMapping("/pets/types")
    List<TypeView> types() {
        return types.findAll(Sort.by("id")).stream().map(type -> new TypeView(type.id, type.name)).toList();
    }

    @GetMapping("/pets/id/{id}")
    PetView petById(@PathVariable @Positive long id) {
        return new PetView(requirePet(id));
    }

    @GetMapping("/pets/code/{code}")
    PetView petByCode(@PathVariable String code) {
        return new PetView(requireCode(code));
    }

    @PostMapping("/pets")
    @ResponseStatus(HttpStatus.CREATED)
    PetView createPet(@Valid @RequestBody PetInput input) {
        Pet pet = new Pet();
        pet.petCode = codes.nextCode();
        return writePet(pet, input);
    }

    @PutMapping("/pets/{id}")
    PetView updatePet(@PathVariable @Positive long id, @Valid @RequestBody PetInput input) {
        return writePet(requirePet(id), input);
    }

    @DeleteMapping("/pets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deletePet(@PathVariable @Positive long id) {
        String workspace = WorkspaceContext.current();
        if (workspace != null && Boolean.TRUE.equals(database.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM public.clinic_branch_pets WHERE workspace_key = ? AND branch_pet_id = ?)
                """, Boolean.class, workspace, id)))
            throw new ApiException(409, "PET_LINKED_TO_BRANCH", "Hồ sơ thú cưng đang liên kết với chức năng đặt lịch.");
        pets.delete(requirePet(id));
    }

    @GetMapping(value = "/pets/{code}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    byte[] qr(@PathVariable String code) throws Exception {
        var matrix = new QRCodeWriter().encode("https://" + domain + qrLink(code).path(), BarcodeFormat.QR_CODE, 320, 320);
        var out = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(matrix, "PNG", out);
        return out.toByteArray();
    }

    record QrLink(String path) {}

    @GetMapping("/pets/{code}/qr-link")
    QrLink qrLink(@PathVariable String code) {
        String petCode = requireCode(code).petCode;
        String workspace = WorkspaceContext.current();
        if (workspace == null) return new QrLink("/pet/" + petCode);
        String proof = WorkspaceContext.key(secret, "pet:" + workspace + ":" + petCode);
        return new QrLink("/shop-pet/" + workspace + "/" + petCode + "?proof=" + proof);
    }

    private Owner requireOwner(long id) {
        return owners.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy chủ nuôi."));
    }

    private Pet requirePet(long id) {
        return pets.findById(id).orElseThrow(() -> ApiException.missing("Không tìm thấy thú cưng."));
    }

    private Pet requireCode(String code) {
        return pets.findByPetCode(code).orElseThrow(() -> ApiException.missing("Không tìm thấy mã thú cưng."));
    }

    private OwnerView writeOwner(Owner owner, OwnerInput input) {
        owner.name = input.name().strip();
        owner.phone = input.phone().strip();
        owner.address = input.address().strip();
        return new OwnerView(owners.save(owner));
    }

    private PetView writePet(Pet pet, PetInput input) {
        requireOwner(input.ownerId());
        if (!types.existsById(input.typeId())) throw ApiException.missing("Không tìm thấy loài thú cưng.");
        pet.name = input.name().strip();
        if (input.breed() != null) pet.breed = input.breed().isBlank() ? null : input.breed().strip();
        pet.birthDate = input.birthDate();
        pet.typeId = input.typeId();
        pet.ownerId = input.ownerId();
        try {
            return new PetView(pets.saveAndFlush(pet));
        } catch (DataIntegrityViolationException error) {
            throw ApiException.invalid("Chủ nuôi hoặc loài thú cưng đã thay đổi.");
        }
    }
}
