package com.vela.features;

import com.vela.entity.Salon;
import com.vela.repository.SalonRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Feature switches at two levels: the admin's platform switches (for example for a school pilot) and each
 * business's own switches. A feature works at a business only when both are on.
 */
@Service
@RequiredArgsConstructor
public class FeatureService {

    private final PlatformFeaturesRepository repo;
    private final SalonFeaturesRepository salonRepo;
    private final SalonRepository salons;
    private final AccessRules access;

    PlatformFeatures row() {
        return repo.findById(PlatformFeatures.SINGLETON_ID)
                .orElseGet(() -> PlatformFeatures.builder().id(PlatformFeatures.SINGLETON_ID).build());
    }

    private SalonFeatures salonRow(Long salonId) {
        return salonRepo.findById(salonId).orElseGet(() -> SalonFeatures.builder().salonId(salonId).build());
    }

    private static boolean on(Boolean b) {
        return !Boolean.FALSE.equals(b);
    }

    /** The platform switches, or (with a business) what actually works at that business. */
    @Transactional(readOnly = true)
    public Map<String, Object> view() {
        return view(null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> view(Long salonId) {
        PlatformFeatures f = row();
        SalonFeatures s = salonId == null ? new SalonFeatures() : salonRow(salonId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studioDiscovery", on(f.getStudioDiscovery()) && on(s.getDiscovery()));
        m.put("booking", on(f.getBooking()) && on(s.getBooking()));
        m.put("reviews", on(f.getReviews()) && on(s.getReviews()));
        m.put("practiceMode", on(f.getPracticeMode()) && on(s.getPracticeMode()));
        m.put("portfolios", on(f.getPortfolios()) && on(s.getPortfolios()));
        m.put("marketing", on(f.getMarketing()) && on(s.getMarketing()));
        if (salonId != null) m.put("salonId", salonId);
        m.put("updatedAt", f.getUpdatedAt());
        m.put("updatedBy", f.getUpdatedBy());
        return m;
    }

    public record Update(Boolean studioDiscovery, Boolean booking, Boolean reviews, Boolean practiceMode, Boolean portfolios,
                         Boolean marketing) {
    }

    @Transactional
    public Map<String, Object> update(Update u) {
        PlatformFeatures f = row();
        if (u.studioDiscovery() != null) f.setStudioDiscovery(u.studioDiscovery());
        if (u.booking() != null) f.setBooking(u.booking());
        if (u.reviews() != null) f.setReviews(u.reviews());
        if (u.practiceMode() != null) f.setPracticeMode(u.practiceMode());
        if (u.portfolios() != null) f.setPortfolios(u.portfolios());
        if (u.marketing() != null) f.setMarketing(u.marketing());
        f.setUpdatedBy(access.current().getEmail());
        repo.save(f);
        return view();
    }

    // ------------------------------------------------------------------ one business's switches

    /** Admins: any business. Staff with "Change hours and chairs": their own. */
    private void requireEditor(Long salonId) {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) return;
        if (!Objects.equals(p.getSalonId(), salonId) || !AccessRules.can(p, Permission.SALON_SETTINGS)) {
            throw new AccessDeniedException("Only the business's manager or director can change its features");
        }
    }

    /** For the settings screen: this business's own choices, the platform's, and the result. */
    @Transactional(readOnly = true)
    public Map<String, Object> salonView(Long salonId) {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getSalonId(), salonId)) {
            throw new AccessDeniedException("You can only see your own business's features");
        }
        Salon salon = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Business not found"));
        SalonFeatures s = salonRow(salonId);
        PlatformFeatures f = row();
        Map<String, Object> own = new LinkedHashMap<>();
        own.put("booking", on(s.getBooking()));
        own.put("studioDiscovery", on(s.getDiscovery()));
        own.put("reviews", on(s.getReviews()));
        own.put("practiceMode", on(s.getPracticeMode()));
        own.put("portfolios", on(s.getPortfolios()));
        own.put("marketing", on(s.getMarketing()));
        Map<String, Object> platform = new LinkedHashMap<>();
        platform.put("booking", on(f.getBooking()));
        platform.put("studioDiscovery", on(f.getStudioDiscovery()));
        platform.put("reviews", on(f.getReviews()));
        platform.put("practiceMode", on(f.getPracticeMode()));
        platform.put("portfolios", on(f.getPortfolios()));
        platform.put("marketing", on(f.getMarketing()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salonId);
        m.put("salonName", salon.getName());
        m.put("salonType", salon.getSalonType());
        m.put("switches", own);
        m.put("platform", platform);
        m.put("canEdit", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.SALON_SETTINGS));
        m.put("updatedAt", s.getUpdatedAt());
        m.put("updatedBy", s.getUpdatedBy());
        return m;
    }

    @Transactional
    public Map<String, Object> updateSalon(Long salonId, Update u) {
        requireEditor(salonId);
        salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Business not found"));
        SalonFeatures s = salonRow(salonId);
        if (u.studioDiscovery() != null) s.setDiscovery(u.studioDiscovery());
        if (u.booking() != null) s.setBooking(u.booking());
        if (u.reviews() != null) s.setReviews(u.reviews());
        if (u.practiceMode() != null) s.setPracticeMode(u.practiceMode());
        if (u.portfolios() != null) s.setPortfolios(u.portfolios());
        if (u.marketing() != null) s.setMarketing(u.marketing());
        s.setUpdatedBy(access.current().getEmail());
        salonRepo.save(s);
        return salonView(salonId);
    }

    // ------------------------------------------------------------------ checks used by other features

    @Transactional(readOnly = true)
    public boolean bookingOn() {
        return on(row().getBooking());
    }

    @Transactional(readOnly = true)
    public boolean reviewsOn() {
        return on(row().getReviews());
    }

    @Transactional(readOnly = true)
    public boolean bookingOn(Long salonId) {
        return bookingOn() && (salonId == null || on(salonRow(salonId).getBooking()));
    }

    @Transactional(readOnly = true)
    public boolean reviewsOn(Long salonId) {
        return reviewsOn() && (salonId == null || on(salonRow(salonId).getReviews()));
    }

    /** Whether this business shows in the studio list and client search. */
    @Transactional(readOnly = true)
    public boolean discoveryOn(Long salonId) {
        return on(row().getStudioDiscovery()) && (salonId == null || on(salonRow(salonId).getDiscovery()));
    }

    /** Businesses that turned their own discovery off (platform switch not included). */
    @Transactional(readOnly = true)
    public java.util.Set<Long> hiddenSalons() {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (SalonFeatures s : salonRepo.findAll()) {
            if (Boolean.FALSE.equals(s.getDiscovery())) out.add(s.getSalonId());
        }
        return out;
    }

    @Transactional(readOnly = true)
    public boolean portfoliosOn(Long salonId) {
        return on(row().getPortfolios()) && (salonId == null || on(salonRow(salonId).getPortfolios()));
    }

    @Transactional(readOnly = true)
    public boolean marketingOn(Long salonId) {
        return on(row().getMarketing()) && (salonId == null || on(salonRow(salonId).getMarketing()));
    }
}
