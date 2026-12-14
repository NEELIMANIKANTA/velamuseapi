package com.vela.pro;

import com.vela.academy.*;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.features.FeatureService;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Portfolios: students and stylists keep photos and videos of their work. Work with a real client is shared outside
 * the business only after the client agrees, in the app or on a signed photo release.
 */
@Service
@RequiredArgsConstructor
public class PortfolioService {

    static final long MAX_PHOTO_BYTES = 15L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;
    static final int MAX_MEDIA = 6;
    static final int MAX_ITEMS = 200;
    private static final Map<String, String> PHOTO_TYPES = Map.of("image/jpeg", "jpg", "image/png", "png",
            "image/webp", "webp", "image/heic", "heic", "image/heif", "heif");
    private static final Map<String, String> VIDEO_TYPES = Map.of("video/mp4", "mp4", "video/quicktime", "mov",
            "video/webm", "webm");

    private final PortfolioItemRepository items;
    private final ProService pros;
    private final VideoStore store;
    private final VideoAssetRepository media;
    private final PracticeSubmissionRepository practice;
    private final UserRepository users;
    private final FeatureService features;
    private final AccessRules access;
    private final Notifier notifier;

    private UserPrincipal pro() {
        UserPrincipal p = access.current();
        if (!ProService.isPro(p)) throw new AccessDeniedException("Portfolios are for stylists, students and managers");
        return p;
    }

    private static String typeOf(MultipartFile f) {
        String t = Optional.ofNullable(f.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if (PHOTO_TYPES.containsKey(t) || VIDEO_TYPES.containsKey(t)) return t;
        String n = Optional.ofNullable(f.getOriginalFilename()).orElse("").toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".heic")) return "image/heic";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".webm")) return "video/webm";
        return t;
    }

    // ------------------------------------------------------------------ uploads

    /** A photo (max 15 MB) or video (max 100 MB) for the caller's portfolio. */
    @Transactional
    public Map<String, Object> upload(MultipartFile file) throws IOException {
        UserPrincipal p = pro();
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("No file was sent");
        String type = typeOf(file);
        boolean video = VIDEO_TYPES.containsKey(type);
        if (!video && !PHOTO_TYPES.containsKey(type)) {
            throw new IllegalArgumentException("Please choose a JPG, PNG, WebP or HEIC photo, or an MP4, MOV or WebM video");
        }
        if (!video && file.getSize() > MAX_PHOTO_BYTES) throw new IllegalArgumentException("Photo is larger than 15 MB");
        if (video && file.getSize() > MAX_VIDEO_BYTES) throw new IllegalArgumentException("Video is larger than 100 MB");
        String id = UUID.randomUUID().toString();
        String ext = video ? VIDEO_TYPES.get(type) : PHOTO_TYPES.get(type);
        String key = "portfolio/" + (p.getSalonId() != null ? p.getSalonId() : "none") + "/" + id + "." + ext;
        try (InputStream in = file.getInputStream()) {
            store.put(key, in, file.getSize(), type);
        }
        media.save(VideoAsset.builder().id(id).kind(video ? VideoAsset.Kind.PRACTICE : VideoAsset.Kind.PHOTO)
                .salonId(p.getSalonId()).ownerUserId(p.getUserId()).contentType(type).sizeBytes(file.getSize())
                .fileName((video ? "video." : "photo.") + ext).storageKey(key).build());
        return pros.mediaJson(id);
    }

    // ------------------------------------------------------------------ my portfolio

    Map<String, Object> itemJson(PortfolioItem it, boolean owner) {
        Map<String, Object> m = pros.publicItem(it);
        m.put("visibility", it.getVisibility());
        m.put("consent", it.getConsent());
        m.put("consentMethod", it.getConsentMethod());
        m.put("consentClientName", it.getConsentClientName());
        m.put("consentAt", it.getConsentAt());
        m.put("fromPracticeId", it.getFromPracticeId());
        m.put("shownOutside", it.showable() && features.portfoliosOn(it.getSalonId()));
        if (owner) {
            m.put("beforeMediaId", it.getBeforeMediaId());
            m.put("mediaIds", it.mediaList());
        }
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> mine() {
        UserPrincipal p = pro();
        Map<String, Object> m = new LinkedHashMap<>(pros.me());
        m.put("items", items.findByOwnerUserIdOrderByCreatedAtDesc(p.getUserId()).stream().map(it -> itemJson(it, true)).toList());
        return m;
    }

    /** Staff of the business (educators and managers) see a student's or stylist's whole portfolio. */
    @Transactional(readOnly = true)
    public Map<String, Object> ofUser(Long userId) {
        UserPrincipal p = access.current();
        User u = users.findById(userId).orElseThrow(() -> new IllegalArgumentException("Not found"));
        Long salonId = u.getSalon() != null ? u.getSalon().getSalonId() : null;
        boolean staff = AccessRules.isAdmin(p) || Objects.equals(p.getUserId(), userId)
                || (salonId != null && Objects.equals(p.getSalonId(), salonId)
                && (AccessRules.can(p, Permission.PRACTICE_GRADE) || AccessRules.can(p, Permission.ANALYTICS_VIEW)
                || AccessRules.can(p, Permission.TEAM_MANAGE) || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM)));
        if (!staff) throw new AccessDeniedException("You can only see portfolios of people at your business");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", u.getUserId());
        m.put("fullName", u.getFullName());
        ProProfile pr = pros.profileOf(userId, salonId);
        m.put("bio", pr.getBio());
        m.put("specialties", ProService.specialtyList(pr.getSpecialties()));
        m.put("items", items.findByOwnerUserIdOrderByCreatedAtDesc(userId).stream().map(it -> itemJson(it, false)).toList());
        return m;
    }

    public record ItemInput(String title, String caption, String serviceName, PortfolioItem.Category category,
                            PortfolioItem.Visibility visibility, String beforeMediaId, List<String> mediaIds,
                            String consentMethod, String clientEmail, String clientName) {
    }

    private String ownMedia(UserPrincipal p, String id, boolean photoOnly) {
        VideoAsset v = media.findById(id).orElseThrow(() -> new IllegalArgumentException("A photo or video wasn't found. Upload it again."));
        if (!Objects.equals(v.getOwnerUserId(), p.getUserId())) throw new AccessDeniedException("You can only use your own photos and videos");
        if (photoOnly && (v.getContentType() == null || !v.getContentType().startsWith("image/"))) {
            throw new IllegalArgumentException("The before picture must be a photo");
        }
        return v.getId();
    }

    private void apply(UserPrincipal p, PortfolioItem it, ItemInput in, boolean creating) {
        String title = in.title() == null ? "" : in.title().trim();
        if (title.length() < 2 || title.length() > 120) throw new IllegalArgumentException("Give it a title (2 to 120 characters)");
        it.setTitle(title);
        String caption = in.caption() == null ? null : in.caption().trim();
        if (caption != null && caption.length() > 600) throw new IllegalArgumentException("Keep the description under 600 characters");
        it.setCaption(caption == null || caption.isEmpty() ? null : caption);
        String service = in.serviceName() == null ? null : in.serviceName().trim();
        if (service != null && service.length() > 80) throw new IllegalArgumentException("Keep the service name under 80 characters");
        it.setServiceName(service == null || service.isEmpty() ? null : service);
        if (creating || in.mediaIds() != null) {
            List<String> ids = in.mediaIds() == null ? List.of() : in.mediaIds().stream().filter(Objects::nonNull).distinct().toList();
            if (ids.isEmpty()) throw new IllegalArgumentException("Add at least one photo or video");
            if (ids.size() > MAX_MEDIA) throw new IllegalArgumentException("Add at most " + MAX_MEDIA + " photos or videos");
            List<String> ok = new ArrayList<>();
            for (String id : ids) ok.add(ownMedia(p, id, false));
            it.setMediaIds(String.join(",", ok));
        }
        if (creating || in.beforeMediaId() != null) {
            String before = in.beforeMediaId() == null || in.beforeMediaId().isBlank() ? null : ownMedia(p, in.beforeMediaId(), true);
            it.setBeforeMediaId(before);
        }
        PortfolioItem.Category cat = in.category() != null ? in.category()
                : it.getCategory() != null ? it.getCategory() : PortfolioItem.Category.OTHER;
        PortfolioItem.Category was = it.getCategory();
        it.setCategory(cat);
        if (cat != PortfolioItem.Category.CLIENT) {
            it.setConsent(PortfolioItem.Consent.NOT_NEEDED);
            it.setConsentMethod(null);
            it.setConsentClientUserId(null);
            it.setConsentClientName(null);
            it.setConsentAt(null);
        } else if (was != PortfolioItem.Category.CLIENT || it.getConsent() == null) {
            it.setConsent(PortfolioItem.Consent.NEEDED);
        }
        if (in.visibility() != null) it.setVisibility(in.visibility());
        if (it.getVisibility() == null) it.setVisibility(PortfolioItem.Visibility.PRIVATE);
    }

    /** Ask the client in the app, or record a signed photo release. */
    private void consent(UserPrincipal p, PortfolioItem it, ItemInput in) {
        if (it.getCategory() != PortfolioItem.Category.CLIENT || in.consentMethod() == null || in.consentMethod().isBlank()) return;
        String method = in.consentMethod().trim().toUpperCase(Locale.ROOT);
        if ("SIGNED".equals(method)) {
            String name = in.clientName() == null ? "" : in.clientName().trim();
            if (name.length() < 2 || name.length() > 160) throw new IllegalArgumentException("Enter the client's name as it is on the photo release");
            it.setConsent(PortfolioItem.Consent.GIVEN);
            it.setConsentMethod("SIGNED");
            it.setConsentClientUserId(null);
            it.setConsentClientName(name);
            it.setConsentAt(LocalDateTime.now());
        } else if ("APP".equals(method)) {
            String email = in.clientEmail() == null ? "" : in.clientEmail().trim().toLowerCase(Locale.ROOT);
            if (!email.contains("@")) throw new IllegalArgumentException("Enter the client's email address");
            User c = users.findByEmail(email).filter(User::isActive)
                    .filter(u -> u.getRoles() != null && u.getRoles().contains(Role.ROLE_CLIENT)).orElse(null);
            if (c == null) {
                throw new IllegalArgumentException("No Vela Muse client uses that email. Ask the client to sign a photo release instead.");
            }
            if (Objects.equals(c.getUserId(), p.getUserId())) throw new IllegalArgumentException("Enter the client's email, not your own");
            boolean again = Objects.equals(c.getUserId(), it.getConsentClientUserId()) && it.getConsent() == PortfolioItem.Consent.REQUESTED;
            it.setConsent(PortfolioItem.Consent.REQUESTED);
            it.setConsentMethod("APP");
            it.setConsentClientUserId(c.getUserId());
            it.setConsentClientName(c.getFullName());
            it.setConsentAt(null);
            if (!again) {
                notifier.inbox(c.getUserId(), "PHOTO_CONSENT", "May " + it.getOwnerName() + " share photos of your hair?",
                        it.getOwnerName() + " would like to show \"" + it.getTitle() + "\" in their portfolio. You decide.",
                        "photo-consent");
            }
        } else {
            throw new IllegalArgumentException("Choose how the client gave permission");
        }
    }

    @Transactional
    public Map<String, Object> create(ItemInput in) {
        UserPrincipal p = pro();
        if (items.findByOwnerUserIdOrderByCreatedAtDesc(p.getUserId()).size() >= MAX_ITEMS) {
            throw new IllegalArgumentException("Your portfolio is full (" + MAX_ITEMS + " pieces). Remove some to add more.");
        }
        User u = users.findById(p.getUserId()).orElseThrow();
        PortfolioItem it = PortfolioItem.builder().ownerUserId(p.getUserId()).ownerName(u.getFullName()).salonId(p.getSalonId()).build();
        apply(p, it, in, true);
        it = items.save(it);
        consent(p, it, in);
        return itemJson(items.save(it), true);
    }

    private PortfolioItem own(Long id) {
        UserPrincipal p = pro();
        PortfolioItem it = items.findById(id).orElseThrow(() -> new IllegalArgumentException("Not found"));
        if (!Objects.equals(it.getOwnerUserId(), p.getUserId())) throw new AccessDeniedException("This isn't your portfolio");
        return it;
    }

    @Transactional
    public Map<String, Object> update(Long id, ItemInput in) {
        PortfolioItem it = own(id);
        UserPrincipal p = access.current();
        apply(p, it, in, false);
        consent(p, it, in);
        return itemJson(items.save(it), true);
    }

    @Transactional
    public void delete(Long id) {
        items.delete(own(id));
    }

    /** Copies a practice piece (photos or video, with the grade's title) into the portfolio. */
    @Transactional
    public Map<String, Object> fromPractice(Long practiceId) {
        UserPrincipal p = pro();
        PracticeSubmission s = practice.findById(practiceId).orElseThrow(() -> new IllegalArgumentException("Practice not found"));
        if (!Objects.equals(s.getStudentUserId(), p.getUserId())) throw new AccessDeniedException("You can only add your own practice");
        if (items.existsByOwnerUserIdAndFromPracticeId(p.getUserId(), practiceId)) {
            throw new IllegalArgumentException("This practice is already in your portfolio");
        }
        List<String> ids = new ArrayList<>(s.photoIdList());
        if (s.getVideoId() != null && !s.getVideoId().isBlank()) ids.add(0, s.getVideoId());
        if (ids.isEmpty()) throw new IllegalArgumentException("This practice has no photos or video");
        User u = users.findById(p.getUserId()).orElseThrow();
        String title = s.getTitle() == null || s.getTitle().isBlank() ? "Practice" : s.getTitle();
        PortfolioItem it = PortfolioItem.builder().ownerUserId(p.getUserId()).ownerName(u.getFullName()).salonId(p.getSalonId())
                .title(title.length() > 120 ? title.substring(0, 120) : title)
                .serviceName(s.getActivity() != null && s.getActivity().length() <= 80 ? s.getActivity() : null)
                .category(PortfolioItem.Category.ASSIGNMENT).visibility(PortfolioItem.Visibility.PRIVATE)
                .consent(PortfolioItem.Consent.NOT_NEEDED)
                .mediaIds(String.join(",", ids.subList(0, Math.min(ids.size(), MAX_MEDIA))))
                .fromPracticeId(practiceId).build();
        return itemJson(items.save(it), true);
    }

    // ------------------------------------------------------------------ the client's side

    /** Photo requests sent to this client, and the permissions they gave. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myConsents() {
        UserPrincipal p = access.current();
        List<Map<String, Object>> out = new ArrayList<>();
        for (PortfolioItem it : items.findByConsentClientUserIdOrderByCreatedAtDesc(p.getUserId())) {
            Map<String, Object> m = pros.publicItem(it);
            m.put("ownerName", it.getOwnerName());
            m.put("consent", it.getConsent());
            m.put("consentAt", it.getConsentAt());
            out.add(m);
        }
        return out;
    }

    /** The client agrees, says no, or later withdraws. */
    @Transactional
    public Map<String, Object> answer(Long itemId, boolean allow) {
        UserPrincipal p = access.current();
        PortfolioItem it = items.findById(itemId).orElseThrow(() -> new IllegalArgumentException("Not found"));
        if (!Objects.equals(it.getConsentClientUserId(), p.getUserId())) throw new AccessDeniedException("This request isn't for you");
        PortfolioItem.Consent before = it.getConsent();
        if (allow) {
            it.setConsent(PortfolioItem.Consent.GIVEN);
        } else {
            it.setConsent(before == PortfolioItem.Consent.GIVEN ? PortfolioItem.Consent.WITHDRAWN : PortfolioItem.Consent.DECLINED);
        }
        it.setConsentAt(LocalDateTime.now());
        items.save(it);
        if (before != it.getConsent()) {
            String who = it.getConsentClientName() != null ? it.getConsentClientName() : "Your client";
            String what = allow ? " agreed: \"" + it.getTitle() + "\" can be shared."
                    : it.getConsent() == PortfolioItem.Consent.WITHDRAWN
                    ? " withdrew permission for \"" + it.getTitle() + "\". It's private again."
                    : " said no to sharing \"" + it.getTitle() + "\". It stays private.";
            notifier.inbox(it.getOwnerUserId(), "PHOTO_CONSENT", allow ? "Photo permission given" : "Photo permission refused",
                    who + what, "portfolio");
        }
        Map<String, Object> m = pros.publicItem(it);
        m.put("ownerName", it.getOwnerName());
        m.put("consent", it.getConsent());
        m.put("consentAt", it.getConsentAt());
        return m;
    }
}
