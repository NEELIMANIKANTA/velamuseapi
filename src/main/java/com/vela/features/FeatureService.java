package com.vela.features;

import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/** Platform switches the admin turns on or off, for example for a school pilot. */
@Service
@RequiredArgsConstructor
public class FeatureService {

    private final PlatformFeaturesRepository repo;
    private final AccessRules access;

    PlatformFeatures row() {
        return repo.findById(PlatformFeatures.SINGLETON_ID)
                .orElseGet(() -> PlatformFeatures.builder().id(PlatformFeatures.SINGLETON_ID).build());
    }

    private static boolean on(Boolean b) {
        return !Boolean.FALSE.equals(b);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> view() {
        PlatformFeatures f = row();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studioDiscovery", on(f.getStudioDiscovery()));
        m.put("booking", on(f.getBooking()));
        m.put("reviews", on(f.getReviews()));
        m.put("practiceMode", on(f.getPracticeMode()));
        m.put("updatedAt", f.getUpdatedAt());
        m.put("updatedBy", f.getUpdatedBy());
        return m;
    }

    public record Update(Boolean studioDiscovery, Boolean booking, Boolean reviews, Boolean practiceMode) {
    }

    @Transactional
    public Map<String, Object> update(Update u) {
        PlatformFeatures f = row();
        if (u.studioDiscovery() != null) f.setStudioDiscovery(u.studioDiscovery());
        if (u.booking() != null) f.setBooking(u.booking());
        if (u.reviews() != null) f.setReviews(u.reviews());
        if (u.practiceMode() != null) f.setPracticeMode(u.practiceMode());
        f.setUpdatedBy(access.current().getEmail());
        repo.save(f);
        return view();
    }

    @Transactional(readOnly = true)
    public boolean bookingOn() {
        return on(row().getBooking());
    }

    @Transactional(readOnly = true)
    public boolean reviewsOn() {
        return on(row().getReviews());
    }
}
