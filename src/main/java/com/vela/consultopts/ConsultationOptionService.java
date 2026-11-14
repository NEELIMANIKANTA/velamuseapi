package com.vela.consultopts;

import com.vela.consultopts.ConsultationOptionDefaults.Def;
import com.vela.consultopts.ConsultationOptionDefaults.Item;
import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/** The choice lists for consultation steps 1-6: built-in defaults, replaced list by list by an admin. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConsultationOptionService {

    static final int MAX_ITEMS = 40;
    static final int MAX_LABEL = 80;
    static final int MAX_DESC = 200;

    private final ConsultationOptionListRepository repo;
    private final AccessRules access;
    private final JsonMapper json = JsonMapper.builder().build();

    /** Every list, as the apps should show it, with the defaults alongside for the admin editor. */
    @Transactional(readOnly = true)
    public Map<String, Object> all() {
        Map<String, ConsultationOptionList> saved = new HashMap<>();
        repo.findAll().forEach(r -> saved.put(r.getListKey(), r));
        List<Map<String, Object>> lists = new ArrayList<>();
        ConsultationOptionDefaults.LISTS.forEach((key, def) -> {
            ConsultationOptionList row = saved.get(key);
            List<Item> items = row == null ? def.items() : withLocked(key, parse(row.getItemsJson(), def), def);
            lists.add(view(key, def, items, row));
        });
        return Map.of("lists", lists);
    }

    @Transactional
    public Map<String, Object> save(String key, List<Map<String, Object>> raw) {
        Def def = def(key);
        List<Item> items = clean(key, def, raw);
        ConsultationOptionList row = repo.findById(key).orElseGet(() -> ConsultationOptionList.builder().listKey(key).build());
        row.setItemsJson(json.writeValueAsString(items));
        row.setUpdatedBy(access.current().getEmail());
        return view(key, def, items, repo.save(row));
    }

    @Transactional
    public Map<String, Object> reset(String key) {
        Def def = def(key);
        repo.deleteById(key);
        return view(key, def, def.items(), null);
    }

    // ------------------------------------------------------------------ helpers

    private static Def def(String key) {
        Def def = ConsultationOptionDefaults.LISTS.get(key);
        if (def == null) throw new IllegalArgumentException("Unknown consultation list: " + key);
        return def;
    }

    /** Adds any locked choice missing from an admin's saved list (for example one added in a later version). */
    private static List<Item> withLocked(String key, List<Item> items, Def def) {
        List<Item> out = new ArrayList<>(items);
        for (String locked : ConsultationOptionDefaults.LOCKED.getOrDefault(key, Set.of())) {
            if (out.stream().noneMatch(i -> i.label().equals(locked))) {
                def.items().stream().filter(i -> i.label().equals(locked)).findFirst().ifPresent(out::add);
            }
        }
        return out;
    }

    private List<Item> parse(String text, Def def) {
        try {
            List<Item> items = json.readValue(text, new TypeReference<List<Item>>() {
            });
            return items == null || items.isEmpty() ? def.items() : items;
        } catch (RuntimeException e) {
            log.warn("Unreadable consultation list, using the default: {}", e.getClass().getSimpleName());
            return def.items();
        }
    }

    private static List<Item> clean(String key, Def def, List<Map<String, Object>> raw) {
        if (raw == null || raw.isEmpty()) throw new IllegalArgumentException("Keep at least one choice in the list.");
        if (raw.size() > MAX_ITEMS) throw new IllegalArgumentException("A list can have at most " + MAX_ITEMS + " choices.");
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> m : raw) {
            String label = str(m.get("label"));
            if (label.isEmpty()) throw new IllegalArgumentException("Every choice needs a name.");
            if (label.length() > MAX_LABEL) throw new IllegalArgumentException("Keep each choice under " + MAX_LABEL + " characters.");
            if (!seen.add(label.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("\"" + label + "\" is in the list twice.");
            String risk = null;
            String desc = null;
            if (def.withRisk()) {
                risk = str(m.get("risk"));
                if (!ConsultationOptionDefaults.RISKS.contains(risk)) {
                    throw new IllegalArgumentException("Choose a risk level for \"" + label + "\": Critical, High, Medium, Low or Safe.");
                }
                desc = str(m.get("desc"));
                if (desc.length() > MAX_DESC) throw new IllegalArgumentException("Keep each note under " + MAX_DESC + " characters.");
                if (desc.isEmpty()) desc = null;
            }
            out.add(new Item(label, risk, desc));
        }
        for (String locked : ConsultationOptionDefaults.LOCKED.getOrDefault(key, Set.of())) {
            if (out.stream().noneMatch(i -> i.label().equals(locked))) {
                throw new IllegalArgumentException("\"" + locked + "\" can't be renamed or removed: the app relies on it.");
            }
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static Map<String, Object> view(String key, Def def, List<Item> items, ConsultationOptionList row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("title", def.title());
        m.put("step", def.step());
        m.put("audience", def.audience());
        m.put("withRisk", def.withRisk());
        m.put("items", items);
        m.put("defaultItems", def.items());
        m.put("locked", ConsultationOptionDefaults.LOCKED.getOrDefault(key, Set.of()));
        m.put("customized", row != null);
        m.put("updatedAt", row == null ? null : row.getUpdatedAt());
        m.put("updatedBy", row == null ? null : row.getUpdatedBy());
        return m;
    }
}
