package vn.petclinic.customers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/internal/clinic-branches")
class ClinicBranches {
    record Branch(String id, String name, String address) {}
    record BranchUpdate(@Size(max = 120) String name, @Size(max = 240) String address) {}
    record RoutedPet(String id, String name, String address, long petId) {}
    record SourcePet(String name, LocalDate birthDate, String type, String breed, long ownerId, String owner, String phone) {}

    private final JdbcTemplate database;
    private final PetCodeService codes;

    ClinicBranches(JdbcTemplate database, PetCodeService codes) {
        this.database = database;
        this.codes = codes;
    }

    @GetMapping
    List<Branch> list() {
        requireCentral();
        return database.query("""
                SELECT workspace_key, display_name, branch_address FROM public.clinic_accounts
                WHERE role = 'SHOP' AND workspace_key IS NOT NULL AND branch_address IS NOT NULL
                ORDER BY lower(display_name), branch_address, workspace_key
                """, (row, index) -> new Branch(row.getString(1), row.getString(2), row.getString(3)));
    }

    @GetMapping("/{id}")
    Branch published(@PathVariable String id) {
        requireCentral();
        return branch(id, true);
    }

    @GetMapping("/current")
    Branch current() {
        return branch(requireWorkspace(), false);
    }

    @PutMapping("/current")
    @Transactional
    Branch update(@Valid @RequestBody BranchUpdate input) {
        return update(requireWorkspace(), input);
    }

    private Branch update(String id, BranchUpdate input) {
        String name = input.name() == null ? null : input.name().strip();
        String address = input.address() == null ? null : input.address().strip();
        if ((name == null && address == null) || "".equals(name) || "".equals(address))
            throw new ApiException(400, "INVALID_INPUT", "Nhập tên shop hoặc địa chỉ hợp lệ.");
        database.update("""
                UPDATE public.clinic_accounts
                SET display_name = COALESCE(?, display_name), branch_address = COALESCE(?, branch_address)
                WHERE role = 'SHOP' AND workspace_key = ?
                """, name, address, id);
        return branch(id, false);
    }

    @GetMapping("/main")
    Branch main() {
        requireCentral();
        return branch(WorkspaceContext.MAIN_CLINIC, false);
    }

    @PutMapping("/main")
    @Transactional
    Branch updateMain(@Valid @RequestBody BranchUpdate input) {
        requireCentral();
        return update(WorkspaceContext.MAIN_CLINIC, input);
    }

    @GetMapping("/pets/{sourcePetId}")
    List<RoutedPet> bookings(@PathVariable @Positive long sourcePetId) {
        requireCentral();
        return database.query("""
                SELECT a.workspace_key, a.display_name, a.branch_address, p.branch_pet_id
                FROM public.clinic_branch_pets p JOIN public.clinic_accounts a ON a.workspace_key = p.workspace_key
                WHERE a.role = 'SHOP' AND p.source_pet_id = ?
                ORDER BY a.workspace_key
                """, (row, index) -> new RoutedPet(row.getString(1), row.getString(2), row.getString(3), row.getLong(4)),
                sourcePetId);
    }

    @PostMapping("/pets/{sourcePetId}")
    @Transactional
    RoutedPet prepareBooking(@PathVariable @Positive long sourcePetId) {
        String id = requireWorkspace();
        Branch branch = branch(id, true);
        var pet = database.query("""
                SELECT p.name, p.birth_date, t.name, p.breed, o.id, o.name, o.phone
                FROM public.pets p JOIN public.pet_types t ON p.type_id = t.id
                    JOIN public.owners o ON p.owner_id = o.id
                WHERE p.id = ? FOR UPDATE OF p, o
                """, (row, index) -> new SourcePet(row.getString(1), row.getObject(2, LocalDate.class),
                row.getString(3), row.getString(4), row.getLong(5), row.getString(6), row.getString(7)), sourcePetId)
                .stream().findFirst().orElseThrow(() -> ApiException.missing("Không tìm thấy thú cưng."));

        var copy = database.query("""
                SELECT branch_pet_id FROM public.clinic_branch_pets WHERE source_pet_id = ? AND workspace_key = ?
                """, (row, index) -> row.getLong(1), sourcePetId, id).stream().findFirst();
        if (copy.isPresent()) return new RoutedPet(id, branch.name(), branch.address(), copy.get());

        long ownerId = database.query("""
                SELECT local.owner_id FROM public.clinic_branch_pets route
                JOIN public.pets source ON route.source_pet_id = source.id
                JOIN pets local ON route.branch_pet_id = local.id
                WHERE route.workspace_key = ? AND source.owner_id = ?
                ORDER BY local.id LIMIT 1
                """, (row, index) -> row.getLong(1), id, pet.ownerId()).stream().findFirst()
                .orElseGet(() -> database.queryForObject("INSERT INTO owners (name, phone, address) VALUES (?, ?, '') RETURNING id",
                        Long.class, pet.owner(), pet.phone()));
        long petId = database.queryForObject("""
                INSERT INTO pets (pet_code, name, birth_date, type_id, breed, owner_id)
                VALUES (?, ?, ?, (SELECT id FROM pet_types WHERE name = ?), ?, ?) RETURNING id
                """, Long.class, codes.nextCode(), pet.name(), pet.birthDate(), pet.type(), pet.breed(), ownerId);
        database.update("""
                INSERT INTO public.clinic_branch_pets (source_pet_id, workspace_key, branch_pet_id) VALUES (?, ?, ?)
                """, sourcePetId, id, petId);
        return new RoutedPet(id, branch.name(), branch.address(), petId);
    }

    private Branch branch(String id, boolean publishedOnly) {
        if (!WorkspaceContext.valid(id)) throw ApiException.missing("Không tìm thấy cơ sở.");
        return database.query("""
                SELECT workspace_key, display_name, branch_address FROM public.clinic_accounts
                WHERE role = 'SHOP' AND workspace_key = ? AND (NOT ? OR branch_address IS NOT NULL)
                """, (row, index) -> new Branch(row.getString(1), row.getString(2), row.getString(3)),
                id, publishedOnly).stream().findFirst().orElseThrow(() -> ApiException.missing("Không tìm thấy cơ sở."));
    }

    private static String requireWorkspace() {
        String id = WorkspaceContext.current();
        if (!WorkspaceContext.valid(id)) throw ApiException.missing("Không tìm thấy cơ sở.");
        return id;
    }

    private static void requireCentral() {
        if (WorkspaceContext.current() != null) throw ApiException.missing("Không tìm thấy đường dẫn.");
    }
}
