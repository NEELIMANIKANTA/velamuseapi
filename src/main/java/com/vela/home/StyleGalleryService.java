package com.vela.home;

import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * The built-in style gallery: hairstyle pictures clients and stylists can pick as inspiration (helps when words
 * and languages differ). Admins manage looks for every studio; a salon manager manages their own studio's.
 */
@Service
@RequiredArgsConstructor
public class StyleGalleryService {

    public static final List<String> CATEGORIES = List.of("Haircut", "Color", "Texture & curls", "Styling", "Braids & updos", "Men's grooming");
    public static final List<String> AUDIENCES = List.of("Women", "Men", "Unisex");
    public static final List<String> LENGTHS = List.of("Short", "Medium", "Long", "Any");

    private final StyleLookRepository looks;
    private final ClientInspirationRepository boards;
    private final HomeContentService home;
    private final AccessRules access;

    /** Active looks for a studio (its own and the every-studio ones), optionally filtered. */
    @Transactional(readOnly = true)
    public Map<String, Object> publicGallery(Long salonId, String category, String audience, String q) {
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        Map<Long, String> names = home.salonNames();
        List<Map<String, Object>> list = looks.findAllByOrderBySortOrderAscIdDesc().stream()
                .filter(l -> Boolean.TRUE.equals(l.getActive()))
                .filter(l -> l.getSalonId() == null || l.getSalonId().equals(salonId))
                .filter(l -> category == null || category.isBlank() || category.equalsIgnoreCase(l.getCategory()))
                .filter(l -> audience == null || audience.isBlank() || "Unisex".equalsIgnoreCase(l.getAudience())
                        || audience.equalsIgnoreCase(l.getAudience()))
                .filter(l -> needle.isEmpty() || (l.getTitle() + " " + Objects.toString(l.getTags(), "") + " "
                        + Objects.toString(l.getDescription(), "") + " " + l.getCategory()).toLowerCase(Locale.ROOT).contains(needle))
                .map(l -> view(l, names)).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("looks", list);
        m.put("categories", CATEGORIES);
        m.put("audiences", AUDIENCES);
        m.put("lengths", LENGTHS);
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> manage(Long salonId) {
        Long scope = home.scopeFor(salonId);
        boolean admin = AccessRules.isAdmin(access.current());
        Map<Long, String> names = home.salonNames();
        return looks.findAllByOrderBySortOrderAscIdDesc().stream()
                .filter(l -> admin && scope == null || Objects.equals(l.getSalonId(), scope) || (!admin && l.getSalonId() == null))
                .map(l -> {
                    Map<String, Object> v = view(l, names);
                    v.put("canEdit", admin || Objects.equals(l.getSalonId(), access.current().getSalonId()));
                    v.put("savedByClients", boards.findByLookId(l.getId()).size());
                    return v;
                }).toList();
    }

    public record LookInput(Long salonId, String title, String imageUrl, String category, String audience, String length,
                            String tags, String description, Boolean active, Integer sortOrder) {
    }

    @Transactional
    public Map<String, Object> save(Long id, LookInput in) {
        StyleLook l = id == null ? new StyleLook() : looks.findById(id).orElseThrow(() -> new IllegalArgumentException("Look not found"));
        if (id != null) home.requireCanManage(l.getSalonId());
        Long salonId = AccessRules.isAdmin(access.current()) ? in.salonId() : access.current().getSalonId();
        home.requireCanManage(salonId);
        String title = trim(in.title());
        if (title == null) throw new IllegalArgumentException("Give the look a name.");
        if (title.length() > 80) throw new IllegalArgumentException("Keep the name under 80 characters.");
        String image = trim(in.imageUrl());
        if (image == null) throw new IllegalArgumentException("Add a picture of the look.");
        if (image.length() > 500 || !(image.startsWith("https://") || image.startsWith("/catalog/images/"))) {
            throw new IllegalArgumentException("Upload a picture, or paste a picture link that starts with https://");
        }
        String category = pick(in.category(), CATEGORIES, "Choose a category.");
        String audience = pick(in.audience() == null ? "Unisex" : in.audience(), AUDIENCES, "Choose who the look is for.");
        String length = in.length() == null || in.length().isBlank() ? "Any" : pick(in.length(), LENGTHS, "Choose a hair length.");
        String tags = trim(in.tags());
        if (tags != null && tags.length() > 300) throw new IllegalArgumentException("Keep the search words under 300 characters.");
        String description = trim(in.description());
        if (description != null && description.length() > 400) throw new IllegalArgumentException("Keep the description under 400 characters.");
        l.setSalonId(salonId);
        l.setTitle(title);
        l.setImageUrl(image);
        l.setCategory(category);
        l.setAudience(audience);
        l.setLength(length);
        l.setTags(tags);
        l.setDescription(description);
        l.setActive(in.active() == null || in.active());
        l.setSortOrder(in.sortOrder() == null ? 0 : in.sortOrder());
        if (id == null) l.setCreatedBy(access.current().getUserId());
        return view(looks.save(l), home.salonNames());
    }

    /** Removes a look; clients who saved it lose it from their boards too. */
    @Transactional
    public Map<String, Object> delete(Long id) {
        StyleLook l = looks.findById(id).orElseThrow(() -> new IllegalArgumentException("Look not found"));
        home.requireCanManage(l.getSalonId());
        boards.deleteAll(boards.findByLookId(id));
        looks.delete(l);
        return Map.of("deleted", true);
    }

    Map<String, Object> view(StyleLook l, Map<Long, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("salonId", l.getSalonId());
        m.put("salonName", l.getSalonId() == null ? null : names.get(l.getSalonId()));
        m.put("title", l.getTitle());
        m.put("imageUrl", l.getImageUrl());
        m.put("category", l.getCategory());
        m.put("audience", l.getAudience());
        m.put("length", l.getLength());
        m.put("tags", l.getTags() == null ? List.of() : Arrays.stream(l.getTags().split(",")).map(String::trim).filter(t -> !t.isEmpty()).toList());
        m.put("description", l.getDescription());
        m.put("active", Boolean.TRUE.equals(l.getActive()));
        m.put("sortOrder", l.getSortOrder() == null ? 0 : l.getSortOrder());
        return m;
    }

    static String pick(String value, List<String> allowed, String message) {
        String v = value == null ? "" : value.trim();
        return allowed.stream().filter(a -> a.equalsIgnoreCase(v)).findFirst().orElseThrow(() -> new IllegalArgumentException(message));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
