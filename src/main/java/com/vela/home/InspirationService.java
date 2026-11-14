package com.vela.home;

import com.vela.academy.VideoLinkSigner;
import com.vela.academy.VideoStore;
import com.vela.catalog.BookingRepository;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;

/**
 * A client's inspiration board: photos they upload (kept private, shown through short-lived signed links) and looks
 * saved from the style gallery. The client sees their own; their studio's staff see it during a consultation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspirationService {

    static final int MAX_PHOTOS = 10;
    static final int MAX_LOOKS = 30;
    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final long LINK_SECONDS = 3600;
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final ClientInspirationRepository boards;
    private final StyleLookRepository looks;
    private final UserRepository users;
    private final BookingRepository bookings;
    private final ConsultationRecordRepository consultations;
    private final VideoStore store;
    private final VideoLinkSigner signer;
    private final AccessRules access;

    // ------------------------------------------------------------------ the client's own board

    @Transactional(readOnly = true)
    public List<Map<String, Object>> mine() {
        return board(access.current().getUserId());
    }

    @Transactional
    public Map<String, Object> addPhoto(MultipartFile file, String note) throws IOException {
        UserPrincipal p = access.current();
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a photo");
        if (file.getSize() > MAX_BYTES) throw new IllegalArgumentException("Photos can be at most 5 MB");
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        if (type.equals("image/jpg")) type = "image/jpeg";
        if (!TYPES.contains(type)) throw new IllegalArgumentException("Use a JPEG, PNG or WebP photo");
        if (boards.countByClientUserIdAndKind(p.getUserId(), "PHOTO") >= MAX_PHOTOS) {
            throw new IllegalArgumentException("You can keep up to " + MAX_PHOTOS + " photos. Remove one to add another.");
        }
        String key = "inspiration/" + p.getUserId() + "/" + UUID.randomUUID();
        try (InputStream in = file.getInputStream()) {
            store.put(key, in, file.getSize(), type);
        }
        ClientInspiration item = boards.save(ClientInspiration.builder().clientUserId(p.getUserId()).kind("PHOTO")
                .storageKey(key).contentType(type).sizeBytes(file.getSize()).note(cleanNote(note)).build());
        return view(item, Map.of());
    }

    public record LookPick(Long lookId, String note) {
    }

    @Transactional
    public Map<String, Object> addLook(LookPick in) {
        UserPrincipal p = access.current();
        StyleLook look = looks.findById(in == null || in.lookId() == null ? -1 : in.lookId())
                .filter(l -> Boolean.TRUE.equals(l.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That look isn't available."));
        List<ClientInspiration> mine = boards.findByClientUserIdOrderByIdDesc(p.getUserId());
        Optional<ClientInspiration> already = mine.stream().filter(i -> look.getId().equals(i.getLookId())).findFirst();
        if (already.isPresent()) return view(already.get(), Map.of(look.getId(), look));
        if (mine.stream().filter(i -> "LOOK".equals(i.getKind())).count() >= MAX_LOOKS) {
            throw new IllegalArgumentException("You can save up to " + MAX_LOOKS + " looks. Remove one to add another.");
        }
        ClientInspiration item = boards.save(ClientInspiration.builder().clientUserId(p.getUserId()).kind("LOOK")
                .lookId(look.getId()).note(cleanNote(in.note())).build());
        return view(item, Map.of(look.getId(), look));
    }

    @Transactional
    public Map<String, Object> remove(Long id) {
        ClientInspiration item = boards.findById(id).orElseThrow(() -> new IllegalArgumentException("Not found"));
        if (!item.getClientUserId().equals(access.current().getUserId())) throw new AccessDeniedException("This isn't yours");
        deleteItem(item);
        return Map.of("deleted", true);
    }

    /** Everything for a person (used when they delete their account). */
    @Transactional
    public void deleteAllFor(Long userId) {
        boards.findByClientUserIdOrderByIdDesc(userId).forEach(this::deleteItem);
    }

    void deleteItem(ClientInspiration item) {
        if (item.getStorageKey() != null) {
            try {
                store.delete(item.getStorageKey());
            } catch (RuntimeException e) {
                log.warn("Could not delete an inspiration photo file: {}", e.getMessage());
            }
        }
        boards.delete(item);
    }

    // ------------------------------------------------------------------ staff: a client's board in the consultation

    /**
     * A client's board for staff: admins always; stylists, students and managers when the client has a booking or a
     * consultation at their studio.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> forClient(String email) {
        UserPrincipal p = access.current();
        boolean staff = AccessRules.isAdmin(p) || AccessRules.has(p, Role.ROLE_MANAGER) || AccessRules.has(p, Role.ROLE_STYLIST)
                || AccessRules.has(p, Role.ROLE_STUDENT);
        if (!staff) throw new AccessDeniedException("Only salon staff can see a client's inspiration board");
        String addr = email == null ? "" : email.trim();
        if (addr.isEmpty()) return Map.of("found", false, "items", List.of());
        User client = users.findByEmail(addr).or(() -> users.findByEmail(addr.toLowerCase(Locale.ROOT))).orElse(null);
        if (client == null) return Map.of("found", false, "items", List.of());
        if (!AccessRules.isAdmin(p) && !sharesStudio(client, p.getSalonId())) {
            return Map.of("found", false, "items", List.of());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("found", true);
        m.put("clientName", client.getFullName());
        m.put("items", board(client.getUserId()));
        return m;
    }

    boolean sharesStudio(User client, Long salonId) {
        if (salonId == null) return false;
        if (client.getSalon() != null && salonId.equals(client.getSalon().getSalonId())) return true;
        boolean booked = bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(client.getUserId()).stream()
                .anyMatch(b -> salonId.equals(b.getSalonId()));
        return booked || consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(client.getEmail()).stream()
                .anyMatch(c -> salonId.equals(c.getSalonId()));
    }

    // ------------------------------------------------------------------ photo files (signed links)

    public record PhotoFile(byte[] bytes, String contentType) {
    }

    /** The photo for a signed link, or null when the link is wrong or expired. */
    @Transactional(readOnly = true)
    public PhotoFile photo(Long id, Long exp, String sig) throws IOException {
        if (exp == null || exp < Instant.now().getEpochSecond() || !signer.valid(signKey(id), exp, sig)) return null;
        ClientInspiration item = boards.findById(id).orElse(null);
        if (item == null || item.getStorageKey() == null) return null;
        long size = item.getSizeBytes() == null ? 0 : item.getSizeBytes();
        try (InputStream in = store.open(item.getStorageKey(), 0, Math.max(0, size - 1))) {
            return new PhotoFile(in.readAllBytes(), item.getContentType());
        }
    }

    // ------------------------------------------------------------------ helpers

    List<Map<String, Object>> board(Long userId) {
        List<ClientInspiration> items = boards.findByClientUserIdOrderByIdDesc(userId);
        Map<Long, StyleLook> lookMap = new HashMap<>();
        items.stream().map(ClientInspiration::getLookId).filter(Objects::nonNull).distinct()
                .forEach(id -> looks.findById(id).ifPresent(l -> lookMap.put(id, l)));
        return items.stream()
                .filter(i -> !"LOOK".equals(i.getKind()) || lookMap.containsKey(i.getLookId()))
                .map(i -> view(i, lookMap)).toList();
    }

    Map<String, Object> view(ClientInspiration i, Map<Long, StyleLook> lookMap) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId());
        m.put("kind", i.getKind());
        m.put("note", i.getNote());
        m.put("createdAt", i.getCreatedAt());
        if ("PHOTO".equals(i.getKind())) {
            long exp = Instant.now().getEpochSecond() + LINK_SECONDS;
            m.put("imageUrl", "/public/inspiration/" + i.getId() + "?exp=" + exp + "&sig=" + signer.sign(signKey(i.getId()), exp));
            m.put("title", "Client photo");
        } else {
            StyleLook l = lookMap.get(i.getLookId());
            m.put("lookId", i.getLookId());
            m.put("imageUrl", l == null ? null : l.getImageUrl());
            m.put("title", l == null ? "Look" : l.getTitle());
            m.put("category", l == null ? null : l.getCategory());
        }
        return m;
    }

    static String signKey(Long id) {
        return "inspiration:" + id;
    }

    static String cleanNote(String note) {
        if (note == null || note.isBlank()) return null;
        String n = note.trim();
        return n.length() > 200 ? n.substring(0, 200) : n;
    }
}
