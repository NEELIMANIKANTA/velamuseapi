package com.vela.features;

import com.vela.entity.Role;
import com.vela.repository.SalonRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/**
 * Each salon or school lists the professional lines it carries (brand + line + category). The consultation
 * AI is told to suggest formulas and products only from these, and the hand-written plan offers them.
 */
@Service
@RequiredArgsConstructor
public class ProductLineService {

    public static final List<String> CATEGORIES = List.of("COLOR", "LIGHTENER", "DEVELOPER", "BOND_CARE", "CARE", "STYLING", "TEXTURE");

    public record Line(String brand, String line, String category) {
    }

    private final SalonProductLinesRepository repo;
    private final SalonRepository salons;
    private final AccessRules access;
    private final JsonMapper json = JsonMapper.builder().build();

    @Transactional(readOnly = true)
    public Map<String, Object> get(Long salonId) {
        UserPrincipal p = access.current();
        Long sid = salonId != null ? salonId : p.getSalonId();
        if (sid == null) return view(null, List.of(), null);
        if (!AccessRules.isAdmin(p) && !sid.equals(p.getSalonId())) throw new AccessDeniedException("Another salon's list");
        SalonProductLines row = repo.findById(sid).orElse(null);
        return view(sid, row == null ? List.of() : parse(row.getItemsJson()), row);
    }

    @Transactional
    public Map<String, Object> save(Long salonId, List<Map<String, Object>> raw) {
        UserPrincipal p = access.current();
        if (salons.findById(salonId).isEmpty()) throw new IllegalArgumentException("Salon not found");
        boolean manager = p.getActiveRole() == Role.ROLE_MANAGER && salonId.equals(p.getSalonId());
        if (!AccessRules.isAdmin(p) && !manager) throw new AccessDeniedException("Only the salon's manager or an admin can change its product lines.");
        List<Line> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> m : raw == null ? List.<Map<String, Object>>of() : raw) {
            String brand = str(m.get("brand"));
            String line = str(m.get("line"));
            String cat = str(m.get("category")).toUpperCase(Locale.ROOT);
            if (brand.isEmpty()) throw new IllegalArgumentException("Every line needs a brand.");
            if (brand.length() > 60 || line.length() > 80) throw new IllegalArgumentException("Keep brand and line names short.");
            if (!CATEGORIES.contains(cat)) cat = "COLOR";
            if (seen.add((brand + "|" + line + "|" + cat).toLowerCase(Locale.ROOT))) lines.add(new Line(brand, line, cat));
        }
        if (lines.size() > 120) throw new IllegalArgumentException("A salon can list up to 120 lines.");
        SalonProductLines row = repo.findById(salonId).orElseGet(() -> SalonProductLines.builder().salonId(salonId).build());
        row.setItemsJson(json.writeValueAsString(lines));
        row.setUpdatedBy(p.getEmail());
        return view(salonId, lines, repo.save(row));
    }

    private List<Line> parse(String text) {
        try {
            return json.readValue(text, new TypeReference<List<Line>>() {
            });
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private Map<String, Object> view(Long salonId, List<Line> lines, SalonProductLines row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salonId);
        m.put("lines", lines);
        m.put("categories", CATEGORIES);
        m.put("updatedAt", row == null ? null : row.getUpdatedAt());
        m.put("updatedBy", row == null ? null : row.getUpdatedBy());
        return m;
    }
}
