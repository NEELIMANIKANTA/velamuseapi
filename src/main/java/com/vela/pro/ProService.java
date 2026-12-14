package com.vela.pro;

import com.vela.academy.VideoAsset;
import com.vela.academy.VideoAssetRepository;
import com.vela.academy.VideoLinkSigner;
import com.vela.billing.BillingService;
import com.vela.catalog.CatalogService;
import com.vela.entity.Salon;
import com.vela.features.FeatureService;
import com.vela.entity.Role;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.*;

/** Professional profiles: bio, specialties, being found in client search, and the portfolio share link. */
@Service
@RequiredArgsConstructor
public class ProService {

    /** The specialties offered as quick picks. Anyone can add their own too. */
    public static final List<String> STANDARD = List.of(
            "Textured hair", "Curly hair", "Extensions", "Corrective color", "Blonding", "Balayage", "Vivid color",
            "Precision cutting", "Men's grooming", "Barbering", "Bridal styling", "Updos", "Keratin and smoothing",
            "Perms and texture", "Scalp care");

    static final int MAX_SPECIALTIES = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ProProfileRepository profiles;
    private final PortfolioItemRepository items;
    private final UserRepository users;
    private final SalonRepository salons;
    private final VideoAssetRepository media;
    private final VideoLinkSigner signer;
    private final FeatureService features;
    private final AccessRules access;
    @org.springframework.beans.factory.annotation.Autowired
    @Lazy
    private BillingService billing;

    // ------------------------------------------------------------------ helpers shared with the portfolio

    static boolean isPro(UserPrincipal p) {
        return AccessRules.has(p, Role.ROLE_STYLIST) || AccessRules.has(p, Role.ROLE_MANAGER)
                || AccessRules.has(p, Role.ROLE_STUDENT);
    }

    static boolean isPro(com.vela.entity.User u) {
        Set<Role> r = u.getRoles() == null ? Set.of() : u.getRoles();
        return r.contains(Role.ROLE_STYLIST) || r.contains(Role.ROLE_MANAGER) || r.contains(Role.ROLE_STUDENT);
    }

    /** Students only (no stylist or manager role): they aren't listed in client search. */
    static boolean studentOnly(com.vela.entity.User u) {
        Set<Role> r = u.getRoles() == null ? Set.of() : u.getRoles();
        return r.contains(Role.ROLE_STUDENT) && !r.contains(Role.ROLE_STYLIST) && !r.contains(Role.ROLE_MANAGER);
    }

    ProProfile profileOf(Long userId, Long salonId) {
        return profiles.findById(userId).orElseGet(() -> ProProfile.builder().userId(userId).salonId(salonId).build());
    }

    static List<String> specialtyList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split("\\|")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** A link anyone holding it can open for a few hours (photos and videos). */
    String mediaUrl(String mediaId) {
        long exp = signer.expiry();
        return "/academy/videos/" + mediaId + "/stream?exp=" + exp + "&sig=" + signer.sign(mediaId, exp);
    }

    Map<String, Object> mediaJson(String id) {
        VideoAsset v = media.findById(id).orElse(null);
        if (v == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.getId());
        m.put("type", v.getContentType() != null && v.getContentType().startsWith("video/") ? "VIDEO" : "PHOTO");
        m.put("url", mediaUrl(v.getId()));
        return m;
    }

    String shareUrl(ProProfile pr) {
        if (pr.getShareToken() == null) return null;
        String web = billing.webAddress();
        if (web.endsWith("/")) web = web.substring(0, web.length() - 1);
        return web + "/p/" + pr.getShareToken();
    }

    private Map<String, Object> profileJson(com.vela.entity.User u, ProProfile pr, boolean mine) {
        Long salonId = u.getSalon() != null ? u.getSalon().getSalonId() : null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", u.getUserId());
        m.put("fullName", u.getFullName());
        m.put("avatarUrl", u.getAvatarUrl());
        m.put("salonId", salonId);
        m.put("salonName", u.getSalon() != null ? u.getSalon().getName() : null);
        m.put("student", studentOnly(u));
        m.put("licensed", u.isLicenseValid());
        m.put("bio", pr.getBio());
        m.put("specialties", specialtyList(pr.getSpecialties()));
        if (mine) {
            m.put("listed", Boolean.TRUE.equals(pr.getListed()));
            m.put("canBeListed", !studentOnly(u));
            m.put("discoveryOn", features.discoveryOn(salonId));
            m.put("portfoliosOn", features.portfoliosOn(salonId));
            m.put("shareUrl", features.portfoliosOn(salonId) ? shareUrl(pr) : null);
            m.put("sharing", pr.getShareToken() != null);
            m.put("standardSpecialties", STANDARD);
        }
        return m;
    }

    // ------------------------------------------------------------------ my profile

    @Transactional(readOnly = true)
    public Map<String, Object> me() {
        UserPrincipal p = access.current();
        if (!isPro(p)) throw new AccessDeniedException("Profiles are for stylists, students and managers");
        com.vela.entity.User u = users.findById(p.getUserId()).orElseThrow();
        return profileJson(u, profileOf(u.getUserId(), p.getSalonId()), true);
    }

    public record ProfileInput(String bio, List<String> specialties, Boolean listed) {
    }

    @Transactional
    public Map<String, Object> saveMe(ProfileInput in) {
        UserPrincipal p = access.current();
        if (!isPro(p)) throw new AccessDeniedException("Profiles are for stylists, students and managers");
        com.vela.entity.User u = users.findById(p.getUserId()).orElseThrow();
        ProProfile pr = profileOf(u.getUserId(), p.getSalonId());
        pr.setSalonId(p.getSalonId());
        if (in.bio() != null) {
            String bio = in.bio().trim();
            if (bio.length() > 400) throw new IllegalArgumentException("Keep the bio under 400 characters");
            pr.setBio(bio.isEmpty() ? null : bio);
        }
        if (in.specialties() != null) {
            LinkedHashMap<String, String> clean = new LinkedHashMap<>();
            for (String s : in.specialties()) {
                if (s == null) continue;
                String t = s.trim().replaceAll("\\s+", " ").replace("|", "/");
                if (t.isEmpty()) continue;
                if (t.length() > 40) throw new IllegalArgumentException("Keep each specialty under 40 characters");
                // Use the standard spelling when it matches one, so search finds everyone.
                String std = STANDARD.stream().filter(x -> x.equalsIgnoreCase(t)).findFirst().orElse(t);
                clean.putIfAbsent(std.toLowerCase(Locale.ROOT), std);
            }
            if (clean.size() > MAX_SPECIALTIES) throw new IllegalArgumentException("Choose at most " + MAX_SPECIALTIES + " specialties");
            pr.setSpecialties(clean.isEmpty() ? null : String.join("|", clean.values()));
        }
        if (in.listed() != null) {
            if (in.listed() && studentOnly(u)) throw new IllegalArgumentException("Students aren't listed in client search");
            pr.setListed(in.listed());
        }
        profiles.save(pr);
        return profileJson(u, pr, true);
    }

    /** Turns the portfolio share link on (a new link each time, so an old one stops working) or off. */
    @Transactional
    public Map<String, Object> share(boolean on) {
        UserPrincipal p = access.current();
        if (!isPro(p)) throw new AccessDeniedException("Portfolios are for stylists, students and managers");
        if (on && !features.portfoliosOn(p.getSalonId())) {
            throw new IllegalArgumentException("Your business has turned portfolio sharing off");
        }
        com.vela.entity.User u = users.findById(p.getUserId()).orElseThrow();
        ProProfile pr = profileOf(u.getUserId(), p.getSalonId());
        pr.setSalonId(p.getSalonId());
        if (on) {
            byte[] b = new byte[18];
            RANDOM.nextBytes(b);
            pr.setShareToken(Base64.getUrlEncoder().withoutPadding().encodeToString(b));
        } else {
            pr.setShareToken(null);
        }
        profiles.save(pr);
        return profileJson(u, pr, true);
    }

    // ------------------------------------------------------------------ client search

    /** Every specialty someone listed uses, standard ones first, for the search chips. */
    @Transactional(readOnly = true)
    public List<String> specialties() {
        access.current();
        LinkedHashSet<String> out = new LinkedHashSet<>(STANDARD);
        for (ProProfile pr : profiles.findByListedTrue()) out.addAll(specialtyList(pr.getSpecialties()));
        return new ArrayList<>(out);
    }

    /** Listed stylists at businesses with discovery on, best match first, then nearest. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> search(String specialty, String q, Double lat, Double lng) {
        UserPrincipal me = access.current();
        String spec = specialty == null ? "" : specialty.trim().toLowerCase(Locale.ROOT);
        String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        boolean located = lat != null && lng != null && Math.abs(lat) <= 90 && Math.abs(lng) <= 180;
        List<ProProfile> listed = profiles.findByListedTrue();
        Map<Long, List<PortfolioItem>> work = new HashMap<>();
        for (PortfolioItem it : items.findByOwnerUserIdIn(listed.stream().map(ProProfile::getUserId).toList())) {
            if (it.showable()) work.computeIfAbsent(it.getOwnerUserId(), k -> new ArrayList<>()).add(it);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (ProProfile pr : listed) {
            com.vela.entity.User u = users.findById(pr.getUserId()).orElse(null);
            if (u == null || !u.isActive() || u.getSalon() == null || !isPro(u) || studentOnly(u)) continue;
            Salon s = u.getSalon();
            if (!s.isActive()) continue;
            boolean ownSalon = Objects.equals(s.getSalonId(), me.getSalonId());
            if (!ownSalon && !features.discoveryOn(s.getSalonId())) continue;
            List<String> specs = specialtyList(pr.getSpecialties());
            if (!spec.isEmpty() && specs.stream().noneMatch(x -> x.toLowerCase(Locale.ROOT).equals(spec))) continue;
            if (!text.isEmpty()) {
                String hay = (u.getFullName() + " " + s.getName() + " " + String.join(" ", specs) + " "
                        + Objects.toString(pr.getBio(), "")).toLowerCase(Locale.ROOT);
                if (!hay.contains(text)) continue;
            }
            Map<String, Object> m = profileJson(u, pr, false);
            Double miles = located && s.getLatitude() != null && s.getLongitude() != null
                    ? Math.round(CatalogServiceDistance.miles(lat, lng, s.getLatitude(), s.getLongitude()) * 10.0) / 10.0 : null;
            m.put("distanceMiles", miles);
            m.put("salonAddress", s.getAddress());
            boolean showWork = features.portfoliosOn(s.getSalonId());
            List<PortfolioItem> mine = showWork ? work.getOrDefault(u.getUserId(), List.of()) : List.of();
            m.put("workCount", mine.size());
            String cover = mine.stream().sorted(Comparator.comparing(PortfolioItem::getCreatedAt).reversed())
                    .flatMap(it -> it.mediaList().stream()).map(media::findById).flatMap(Optional::stream)
                    .filter(v -> v.getContentType() != null && v.getContentType().startsWith("image/"))
                    .map(v -> mediaUrl(v.getId())).findFirst().orElse(null);
            m.put("coverUrl", cover);
            out.add(m);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> (Double) m.get("distanceMiles"), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(m -> String.valueOf(m.get("fullName"))));
        return out;
    }

    /** One professional as clients see them: profile and shared work. */
    @Transactional(readOnly = true)
    public Map<String, Object> pro(Long userId) {
        UserPrincipal me = access.current();
        com.vela.entity.User u = users.findById(userId).orElseThrow(() -> new IllegalArgumentException("Not found"));
        ProProfile pr = profileOf(userId, null);
        Long salonId = u.getSalon() != null ? u.getSalon().getSalonId() : null;
        boolean sameSalon = Objects.equals(salonId, me.getSalonId()) && salonId != null;
        boolean visible = AccessRules.isAdmin(me) || sameSalon
                || (Boolean.TRUE.equals(pr.getListed()) && u.isActive() && !studentOnly(u) && features.discoveryOn(salonId));
        if (!visible || !isPro(u)) throw new IllegalArgumentException("Not found");
        Map<String, Object> m = profileJson(u, pr, false);
        List<Map<String, Object>> work = new ArrayList<>();
        if (features.portfoliosOn(salonId)) {
            for (PortfolioItem it : items.findByOwnerUserIdOrderByCreatedAtDesc(userId)) {
                if (it.showable()) work.add(publicItem(it));
            }
        }
        m.put("work", work);
        return m;
    }

    /** A portfolio item as people outside the business see it: no client names. */
    Map<String, Object> publicItem(PortfolioItem it) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("title", it.getTitle());
        m.put("caption", it.getCaption());
        m.put("serviceName", it.getServiceName());
        m.put("category", it.getCategory());
        m.put("before", it.getBeforeMediaId() == null ? null : mediaJson(it.getBeforeMediaId()));
        m.put("media", it.mediaList().stream().map(this::mediaJson).filter(Objects::nonNull).toList());
        m.put("createdAt", it.getCreatedAt());
        return m;
    }

    /** The public portfolio page behind a share link (no sign-in). */
    @Transactional(readOnly = true)
    public Map<String, Object> shared(String token) {
        ProProfile pr = token == null || token.length() < 10 ? null : profiles.findByShareToken(token).orElse(null);
        com.vela.entity.User u = pr == null ? null : users.findById(pr.getUserId()).orElse(null);
        Long salonId = u == null || u.getSalon() == null ? null : u.getSalon().getSalonId();
        if (u == null || !u.isActive() || !features.portfoliosOn(salonId)) {
            throw new PortfolioGoneException("This portfolio link isn't available any more.");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fullName", u.getFullName());
        m.put("avatarUrl", u.getAvatarUrl());
        m.put("salonName", u.getSalon() != null ? u.getSalon().getName() : null);
        m.put("student", studentOnly(u));
        m.put("bio", pr.getBio());
        m.put("specialties", specialtyList(pr.getSpecialties()));
        List<Map<String, Object>> work = new ArrayList<>();
        for (PortfolioItem it : items.findByOwnerUserIdOrderByCreatedAtDesc(u.getUserId())) {
            if (it.showable()) work.add(publicItem(it));
        }
        m.put("work", work);
        return m;
    }

    /** 410: the share link was turned off, renewed, or the business switched sharing off. */
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.GONE)
    public static class PortfolioGoneException extends RuntimeException {
        public PortfolioGoneException(String message) {
            super(message);
        }
    }

    /** Same formula as the studio list's distances. */
    static final class CatalogServiceDistance {
        static double miles(double lat1, double lon1, double lat2, double lon2) {
            double r = 3958.8;
            double dLat = Math.toRadians(lat2 - lat1);
            double dLon = Math.toRadians(lon2 - lon1);
            double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                    + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
            return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
        }
    }
}
