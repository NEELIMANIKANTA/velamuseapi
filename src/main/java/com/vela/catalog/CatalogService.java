package com.vela.catalog;

import com.vela.config.UsTimeZones;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/**
 * Service menu, bookings and reviews (stored on the server; the app used to keep them on the phone).
 * <ul>
 *   <li>Menu: everyone signed in reads active services; admin edits all, a manager their salon's,
 *       a stylist their own personal services.</li>
 *   <li>Bookings: a client books for themselves; staff book walk-ins for their salon. A stylist can't be
 *       double-booked and nothing can be booked in the past (salon's local time).</li>
 *   <li>Reviews: only after a completed booking, once per booking.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogService {

    static final int SLOT_MINUTES = 30;
    /** Same default as the chair board when a manager hasn't set a chair count. */
    static final int DEFAULT_CHAIRS = 6;
    static final int MAX_CHAIRS = 32;

    private final ServiceCategoryRepository categories;
    private final ServiceOfferingRepository services;
    private final BookingRepository bookings;
    private final ServiceReviewRepository reviews;
    private final SalonRepository salons;
    private final UserRepository users;
    private final AccessRules access;
    private final SalonScheduleRepository schedules;
    private final com.vela.leave.LeaveRequestRepository leaves;
    private final com.vela.repository.SalonChairSettingsRepository chairSettings;
    private final WaitlistRepository waitlist;
    private final com.vela.notify.Notifier notifier;
    private final com.vela.billing.StudioPaymentService studioPayments;
    private final com.vela.features.FeatureService features;
    private final com.vela.billing.BillingService billing;
    private final com.vela.home.HomeContentService homeContent;
    private final com.vela.home.PackagePurchaseService packagePurchases;
    private final com.vela.repository.ConsultationRecordRepository consultations;

    /** How far ahead clients can book; members of a plan with "book ahead" get more. */
    static final int CLIENT_BOOKING_DAYS = 90;

    /** Default hours before a visit inside which a client cancellation counts as late. */
    static final int DEFAULT_CANCEL_WINDOW_HOURS = 24;
    /** Open waitlist spots one client can hold at a time. */
    static final int MAX_WAITLIST_PER_CLIENT = 5;

    // ------------------------------------------------------------------ roles

    private static boolean isAdmin(UserPrincipal p) {
        return AccessRules.isAdmin(p);
    }

    private static boolean isManager(UserPrincipal p) {
        return AccessRules.has(p, Role.ROLE_MANAGER);
    }

    private static boolean isStylist(UserPrincipal p) {
        return AccessRules.has(p, Role.ROLE_STYLIST);
    }

    private static boolean isStaff(UserPrincipal p) {
        return isAdmin(p) || isManager(p) || isStylist(p);
    }

    public ZoneId zoneOf(Long salonId) {
        Salon s = salonId != null ? salons.findById(salonId).orElse(null) : null;
        return ZoneId.of(UsTimeZones.orDefault(s != null ? s.getTimeZone() : null));
    }

    // ------------------------------------------------------------------ seed (first start)

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seedDefaults() {
        if (categories.count() == 0) {
            String[] names = {"Haircut", "Color & Highlights", "Styling & Blowout", "Men's Grooming",
                    "Hair & Scalp Care", "Texture & Curls"};
            for (int i = 0; i < names.length; i++) {
                categories.save(ServiceCategory.builder().name(names[i]).displayOrder(i).build());
            }
            log.info("Seeded {} service categories", names.length);
        }
        if (services.count() == 0) {
            services.saveAll(List.of(
                    seed("Signature Precision Haircut", "Haircut", 65.0, 45, "Women",
                            "Tailored dry and wet scissor cut, scalp wash, temple massage and blowout finish."),
                    seed("Scissor & Razor Fade", "Men's Grooming", 45.0, 35, "Men",
                            "Clipper fade, shear-over-comb texture, razor neckline and hot towel."),
                    seed("Balayage & Gloss", "Color & Highlights", 185.0, 120, "Women",
                            "Freehand painted lightening, root shadow, toning gloss and bond-building rinse."),
                    seed("Silk Press & Thermal Care", "Styling & Blowout", 85.0, 60, "Women",
                            "Clarifying wash, steam mask, heat protection and silk press."),
                    seed("Bond Repair Treatment", "Hair & Scalp Care", 55.0, 30, "Unisex",
                            "Restorative treatment for chemically stressed hair; improves strength and elasticity."),
                    seed("Blowout & Style", "Styling & Blowout", 55.0, 45, "Women",
                            "Wash, volumizing blowout and finish with soft waves or sleek straight."),
                    seed("Root Touch-Up & Gloss", "Color & Highlights", 95.0, 75, "Unisex",
                            "Single-process root color matched to your shade, plus a shine gloss."),
                    seed("Curl Defining Cut", "Texture & Curls", 95.0, 75, "Unisex",
                            "Dry, curl-by-curl cut with hydrating wash and diffused definition."),
                    seed("Beard Sculpt & Hot Towel", "Men's Grooming", 35.0, 30, "Men",
                            "Beard shaping, straight-razor lines, hot towel and conditioning oil.")));
            services.findAll().forEach(s -> {
                if ("Signature Precision Haircut".equals(s.getName()) || "Balayage & Gloss".equals(s.getName())) {
                    s.setPopular(true);
                    s.setFeatured(true);
                    services.save(s);
                }
            });
            log.info("Seeded the default service menu");
        }
        if (sampleServices) topUpSampleServices();
        // Starter services that still have no photo get a stock photo (staff can replace it any time).
        services.findAll().forEach(s -> {
            String photo = STARTER_PHOTOS.get(s.getName());
            if ((s.getImageUrl() == null || s.getImageUrl().isBlank()) && photo != null && "ROLE_ADMIN".equals(s.getCreatedByRole())) {
                s.setImageUrl(photo);
                services.save(s);
            }
        });
    }

    private static String stock(String id) {
        return "https://images.unsplash.com/photo-" + id + "?auto=format&fit=crop&w=900&q=80";
    }

    private static final Map<String, String> STARTER_PHOTOS = Map.of(
            "Signature Precision Haircut", stock("1560869713-7d0a29430803"),
            "Scissor & Razor Fade", stock("1622286342621-4bd786c2447c"),
            "Balayage & Gloss", stock("1522337360788-8b13dee7a37e"),
            "Silk Press & Thermal Care", stock("1595476108010-b4d1f102b1b1"),
            "Bond Repair Treatment", stock("1527799820374-dcf8d9d4a388"),
            "Blowout & Style", stock("1562322140-8baeececf3df"),
            "Root Touch-Up & Gloss", stock("1580618672591-eb180b1a973f"),
            "Curl Defining Cut", stock("1519699047748-de8e457a634e"),
            "Beard Sculpt & Hot Towel", stock("1503951914875-452162b0f3f1"));

    /** Test and demo menus: top every category up to 4 services (VELA_SEED_SAMPLE_SERVICES=true). Off by default. */
    @org.springframework.beans.factory.annotation.Value("${vela.seed.sample-services:false}")
    private boolean sampleServices;

    static final int SAMPLE_PER_CATEGORY = 4;

    /** Name, category, price, minutes, audience, description, rebook weeks (null = no rebook reminder), Pexels photo id. */
    private record Sample(String name, String cat, double price, int minutes, String audience, String desc, Integer weeks, long photo) {
        /** A free Pexels photo (free for commercial use; staff can replace it any time). */
        String photoUrl() {
            return "https://images.pexels.com/photos/" + photo + "/pexels-photo-" + photo + ".jpeg?auto=compress&cs=tinysrgb&w=900";
        }
    }

    private static final List<Sample> SAMPLES = List.of(
            new Sample("Long Layers Cut", "Haircut", 75, 60, "Women", "Soft long layers for movement and easy styling.", 6, 3992875),
            new Sample("Bob & Lob Cut", "Haircut", 70, 50, "Women", "A sharp bob or lob shaped to your face and hair type.", 6, 17784004),
            new Sample("Fringe & Face-Frame Trim", "Haircut", 25, 20, "Women", "A quick trim of your fringe or face-framing pieces.", 4, 6487882),
            new Sample("Kids' Haircut", "Haircut", 35, 30, "Unisex", "A gentle, quick cut for children under 12.", 6, 3356170),
            new Sample("Full Highlights", "Color & Highlights", 210, 150, "Women", "Brightness from root to end with foils, finished with a toner.", 10, 3993323),
            new Sample("Gloss & Tone Refresh", "Color & Highlights", 70, 45, "Women", "Adds shine and refreshes faded or brassy color.", 6, 7984818),
            new Sample("Gray Blending Color", "Color & Highlights", 110, 75, "Women", "Softly blends gray for a natural, low-upkeep result.", 6, 3993312),
            new Sample("Vivid Fashion Color", "Color & Highlights", 240, 180, "Women", "Bold pastel or vivid shades, with bond protection.", 6, 16751976),
            new Sample("Express Blowout", "Styling & Blowout", 40, 30, "Women", "A quick smooth or bouncy blow-dry.", 1, 1654834),
            new Sample("Beach Waves Styling", "Styling & Blowout", 60, 45, "Women", "Loose, lived-in waves that last for days.", 2, 3065171),
            new Sample("Updo & Event Styling", "Styling & Blowout", 95, 60, "Women", "An elegant updo or styled look for weddings and events.", null, 10561323),
            new Sample("Braids & Twists Styling", "Styling & Blowout", 90, 75, "Women", "Protective braids or twists, styled to suit you.", 4, 13212603),
            new Sample("Classic Men's Cut", "Men's Grooming", 45, 40, "Men", "A clean scissor and clipper cut with a hot-towel finish.", 4, 3998397),
            new Sample("Beard Trim & Line-Up", "Men's Grooming", 25, 20, "Men", "Beard shaping with a crisp line-up.", 2, 3998417),
            new Sample("Gray Blending for Men", "Men's Grooming", 45, 30, "Men", "Natural-looking gray blending in under 30 minutes.", 6, 9992819),
            new Sample("Hot Towel Shave", "Men's Grooming", 40, 30, "Men", "A classic straight-razor shave with hot towels.", 3, 897262),
            new Sample("Scalp Detox Treatment", "Hair & Scalp Care", 65, 45, "Unisex", "Clears build-up and calms an itchy or oily scalp.", 6, 3993449),
            new Sample("Deep Hydration Mask", "Hair & Scalp Care", 45, 30, "Unisex", "Intense moisture for dry, brittle or color-treated hair.", 4, 3993290),
            new Sample("Keratin Smoothing Treatment", "Hair & Scalp Care", 250, 150, "Women", "Smooths frizz for up to three months.", 12, 8468036),
            new Sample("Hair Loss Scalp Consultation", "Hair & Scalp Care", 40, 30, "Unisex", "A scalp check and a plan for thinning or shedding hair.", 8, 7755461),
            new Sample("Curl Hydration Treatment", "Texture & Curls", 65, 45, "Unisex", "Moisture and definition for curly and coily hair.", 6, 1858175),
            new Sample("Curly Refresh & Define", "Texture & Curls", 55, 45, "Women", "Wash, define and diffuse to bring curls back to life.", 4, 4668513),
            new Sample("Loc Retwist & Style", "Texture & Curls", 95, 90, "Unisex", "Retwist new growth and style your locs.", 6, 6521336),
            new Sample("Perm & Body Wave", "Texture & Curls", 140, 120, "Women", "Lasting body or soft waves for straight hair.", 12, 3065207));

    /**
     * Adds sample services (in the order above) to each category that has fewer than 4 active ones, gives sample
     * services without a picture their photo, and adds sample Home banners when there are none.
     * Never adds a name that already exists, so it is safe on every start.
     */
    void topUpSampleServices() {
        List<ServiceOffering> all = services.findAll();
        java.util.Set<String> names = new java.util.HashSet<>();
        Map<String, Integer> active = new java.util.HashMap<>();
        for (ServiceOffering s : all) {
            names.add(s.getName().trim().toLowerCase(Locale.ROOT));
            if (Boolean.TRUE.equals(s.getActive())) active.merge(s.getCategory(), 1, Integer::sum);
            // Sample services made earlier get their photo and the right Women/Men/Unisex (a picture staff set is kept).
            SAMPLES.stream().filter(x -> x.name().equals(s.getName())).findFirst().ifPresent(x -> {
                if (!"ROLE_ADMIN".equals(s.getCreatedByRole())) return;
                boolean changed = false;
                if (s.getImageUrl() == null || s.getImageUrl().isBlank()) {
                    s.setImageUrl(x.photoUrl());
                    changed = true;
                }
                if (!x.audience().equals(s.getTargetAudience())) {
                    s.setTargetAudience(x.audience());
                    changed = true;
                }
                if (changed) services.save(s);
            });
        }
        int added = 0;
        for (Sample x : SAMPLES) {
            if (active.getOrDefault(x.cat(), 0) >= SAMPLE_PER_CATEGORY || names.contains(x.name().toLowerCase(Locale.ROOT))) continue;
            ServiceOffering s = seed(x.name(), x.cat(), x.price(), x.minutes(), x.audience(), x.desc());
            s.setRebookWeeks(x.weeks());
            s.setImageUrl(x.photoUrl());
            services.save(s);
            names.add(x.name().toLowerCase(Locale.ROOT));
            active.merge(x.cat(), 1, Integer::sum);
            added++;
        }
        if (added > 0) log.info("Added {} sample services so each category has {}", added, SAMPLE_PER_CATEGORY);
        // Nothing marked Popular yet: mark a few samples so the Popular row has something to show.
        if (services.findAll().stream().noneMatch(s -> Boolean.TRUE.equals(s.getActive())
                && (Boolean.TRUE.equals(s.getPopular()) || Boolean.TRUE.equals(s.getFeatured())))) {
            java.util.Set<String> picks = java.util.Set.of("Full Highlights", "Classic Men's Cut", "Express Blowout", "Curl Hydration Treatment");
            services.findAll().stream().filter(s -> picks.contains(s.getName())).forEach(s -> {
                s.setPopular(true);
                services.save(s);
            });
        }
        Map<String, Long> ids = new java.util.HashMap<>();
        services.findAll().forEach(s -> ids.put(s.getName(), s.getId()));
        homeContent.seedSampleBanners(ids);
    }

    private static ServiceOffering seed(String name, String cat, double price, int minutes, String audience, String desc) {
        return ServiceOffering.builder().name(name).category(cat).price(price).durationMinutes(minutes)
                .targetAudience(audience).description(desc).createdByRole("ROLE_ADMIN").build();
    }

    // ------------------------------------------------------------------ categories

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listCategories() {
        UserPrincipal p = access.current();
        boolean all = isAdmin(p) || isManager(p);
        return categories.findAllByOrderByDisplayOrderAscNameAsc().stream()
                .filter(c -> all || Boolean.TRUE.equals(c.getActive()))
                .map(this::categoryJson).toList();
    }

    @Transactional
    public Map<String, Object> saveCategory(Long id, String name, String description, String iconName, Boolean active) {
        UserPrincipal p = access.current();
        if (!isAdmin(p) && !isManager(p)) throw new AccessDeniedException("Only admins and managers can edit categories");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Category name is required");
        String clean = name.trim();
        categories.findByNameIgnoreCase(clean).ifPresent(existing -> {
            if (!existing.getId().equals(id)) throw new IllegalArgumentException("A category with this name already exists");
        });
        ServiceCategory c = id != null
                ? categories.findById(id).orElseThrow(() -> new IllegalArgumentException("Category not found"))
                : ServiceCategory.builder().displayOrder((int) categories.count()).build();
        c.setName(clean);
        c.setDescription(description != null ? description.trim() : null);
        c.setIconName(iconName);
        if (active != null) c.setActive(active);
        return categoryJson(categories.save(c));
    }

    @Transactional
    public void deleteCategory(Long id) {
        UserPrincipal p = access.current();
        if (!isAdmin(p)) throw new AccessDeniedException("Only admins can delete categories");
        ServiceCategory c = categories.findById(id).orElseThrow(() -> new IllegalArgumentException("Category not found"));
        if (services.countByCategoryIgnoreCase(c.getName()) > 0) {
            throw new IllegalArgumentException("Move or delete the services in this category first");
        }
        categories.delete(c);
    }

    // ------------------------------------------------------------------ public (no sign-in): website and guest browsing

    /**
     * Active services as anyone may see them (like a salon's printed menu): no ids of people,
     * no inactive items. With a salon, that salon's menu plus services offered everywhere.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicServices(Long salonId) {
        List<ServiceOffering> list = salonId == null
                ? services.findAllByOrderByCategoryAscNameAsc()
                : services.findBySalonIdOrSalonIdIsNullOrderByCategoryAscNameAsc(salonId);
        return list.stream().filter(s -> Boolean.TRUE.equals(s.getActive())).map(s -> {
            Map<String, Object> m = serviceJson(s);
            m.remove("stylistId");
            m.remove("createdByRole");
            m.remove("createdAt");
            return m;
        }).toList();
    }

    /** Active salons with today's hours, nearest first when a location is given. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicSalons(Double lat, Double lng) {
        return salonsInternal(lat, lng, Set.of());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicCategories() {
        return categories.findAll().stream().filter(c -> !Boolean.FALSE.equals(c.getActive()))
                .sorted(Comparator.comparing(c -> c.getDisplayOrder() == null ? 999 : c.getDisplayOrder()))
                .map(this::categoryJson).toList();
    }

    // ------------------------------------------------------------------ services (menu)

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listServices(Long salonId) {
        UserPrincipal p = access.current();
        Long scope = salonId != null ? salonId : p.getSalonId();
        List<ServiceOffering> list = (isAdmin(p) && salonId == null)
                ? services.findAllByOrderByCategoryAscNameAsc()
                : services.findBySalonIdOrSalonIdIsNullOrderByCategoryAscNameAsc(scope);
        boolean seeInactive = isStaff(p);
        return list.stream().filter(s -> seeInactive || Boolean.TRUE.equals(s.getActive())).map(this::serviceJson).toList();
    }

    public record ServiceInput(String name, String category, String description, Double price, Double discountPrice,
                               Integer durationMinutes, String targetAudience, Long salonId, Boolean personal,
                               String imageUrl, Boolean active, Boolean popular, Boolean featured, List<String> tags,
                               Integer rebookWeeks) {}

    @Transactional
    public Map<String, Object> saveService(Long id, ServiceInput in) {
        UserPrincipal p = access.current();
        if (!isStaff(p)) throw new AccessDeniedException("Only salon staff can edit the service menu");
        ServiceOffering s = id != null
                ? services.findById(id).orElseThrow(() -> new IllegalArgumentException("Service not found"))
                : new ServiceOffering();
        if (id != null) requireCanEdit(p, s);

        if (in.name() == null || in.name().isBlank()) throw new IllegalArgumentException("Service name is required");
        if (in.price() == null || in.price() < 0) throw new IllegalArgumentException("Enter a price of $0 or more");
        if (in.durationMinutes() == null || in.durationMinutes() < 5 || in.durationMinutes() > 600) {
            throw new IllegalArgumentException("Duration must be between 5 and 600 minutes");
        }
        if (in.discountPrice() != null && (in.discountPrice() < 0 || in.discountPrice() >= in.price())) {
            throw new IllegalArgumentException("Discount price must be lower than the price");
        }
        String category = in.category() != null ? in.category().trim() : "";
        if (categories.findByNameIgnoreCase(category).isEmpty()) throw new IllegalArgumentException("Unknown category: " + category);

        // Where it is offered and by whom
        if (isAdmin(p)) {
            s.setSalonId(in.salonId());
        } else {
            s.setSalonId(p.getSalonId());
        }
        boolean personal = !isAdmin(p) && !isManager(p) || Boolean.TRUE.equals(in.personal());
        if (personal && isStylist(p)) {
            s.setStylistId(p.getUserId());
            s.setStylistName(p.getFullName());
        } else if (!personal) {
            s.setStylistId(null);
            s.setStylistName(null);
        }
        if (id == null) s.setCreatedByRole(isAdmin(p) ? "ROLE_ADMIN" : isManager(p) ? "ROLE_MANAGER" : "ROLE_STYLIST");

        s.setName(in.name().trim());
        s.setCategory(categories.findByNameIgnoreCase(category).get().getName());
        s.setDescription(in.description() != null ? in.description().trim() : null);
        s.setPrice(round2(in.price()));
        s.setDiscountPrice(in.discountPrice() != null ? round2(in.discountPrice()) : null);
        s.setDurationMinutes(in.durationMinutes());
        s.setTargetAudience(in.targetAudience() != null ? in.targetAudience() : "Unisex");
        s.setImageUrl(cleanImageUrl(in.imageUrl()));
        if (in.active() != null) s.setActive(in.active());
        if (in.popular() != null) s.setPopular(in.popular());
        if (in.featured() != null) s.setFeatured(in.featured());
        s.setTags(in.tags() != null ? String.join(",", in.tags()) : null);
        if (in.rebookWeeks() != null) {
            if (in.rebookWeeks() < 0 || in.rebookWeeks() > 52) throw new IllegalArgumentException("Rebook reminder must be 1 to 52 weeks (or off)");
            s.setRebookWeeks(in.rebookWeeks() == 0 ? null : in.rebookWeeks());
        }
        return serviceJson(services.save(s));
    }

    /** A photo must be one we host (/catalog/images/...) or a web address; never a phone's own file path. */
    static String cleanImageUrl(String url) {
        if (url == null || url.isBlank()) return null;
        String u = url.trim();
        if (u.startsWith("/catalog/images/") || u.startsWith("https://") || u.startsWith("http://")) {
            return u.length() > 500 ? null : u;
        }
        throw new IllegalArgumentException("Upload the photo again; it was not saved on the server");
    }

    @Transactional
    public void deleteService(Long id) {
        UserPrincipal p = access.current();
        ServiceOffering s = services.findById(id).orElseThrow(() -> new IllegalArgumentException("Service not found"));
        requireCanEdit(p, s);
        services.delete(s);
    }

    private void requireCanEdit(UserPrincipal p, ServiceOffering s) {
        if (isAdmin(p)) return;
        if (s.getSalonId() == null) throw new AccessDeniedException("Only admins can change services offered at every salon");
        if (!Objects.equals(s.getSalonId(), p.getSalonId())) throw new AccessDeniedException("This service belongs to another salon");
        if (isManager(p)) return;
        if (isStylist(p) && Objects.equals(s.getStylistId(), p.getUserId())) return;
        throw new AccessDeniedException("Stylists can only change their own services");
    }

    // ------------------------------------------------------------------ salons near the client

    /**
     * Active salons, nearest first when the client's location is given (miles, US).
     * Each includes today's hours (salon time), whether it is open now, and its chair count.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> salons(Double lat, Double lng) {
        UserPrincipal p = access.current();
        if (isAdmin(p)) return salonsInternal(lat, lng, null);
        // A business that turned discovery off still shows to its own people and to clients who visit it.
        Set<Long> keep = new HashSet<>();
        if (p.getSalonId() != null) keep.add(p.getSalonId());
        for (Booking b : bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(p.getUserId())) {
            if (b.getSalonId() != null) keep.add(b.getSalonId());
        }
        return salonsInternal(lat, lng, keep);
    }

    /** {@code keep}: hidden businesses to show anyway; null shows every business (admins). */
    private List<Map<String, Object>> salonsInternal(Double lat, Double lng, Set<Long> keep) {
        boolean located = lat != null && lng != null && Math.abs(lat) <= 90 && Math.abs(lng) <= 180;
        Set<Long> hidden = keep == null ? Set.of() : features.hiddenSalons();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Salon s : salons.findByActive(true)) {
            if (hidden.contains(s.getSalonId()) && !keep.contains(s.getSalonId())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("salonId", s.getSalonId());
            m.put("name", s.getName());
            m.put("address", s.getAddress());
            m.put("phone", s.getPhone());
            m.put("imageUrl", s.getImageUrl());
            m.put("latitude", s.getLatitude());
            m.put("longitude", s.getLongitude());
            Double miles = located && s.getLatitude() != null && s.getLongitude() != null
                    ? Math.round(milesBetween(lat, lng, s.getLatitude(), s.getLongitude()) * 10.0) / 10.0
                    : null;
            m.put("distanceMiles", miles);
            ZoneId zone = zoneOf(s.getSalonId());
            LocalDateTime now = LocalDateTime.now(zone);
            SalonSchedule.Hours today = hoursFor(s.getSalonId(), now.toLocalDate());
            m.put("timeZone", zone.getId());
            m.put("todayOpen", today != null ? today.open().toString() : null);
            m.put("todayClose", today != null ? today.close().toString() : null);
            m.put("openNow", today != null && !now.toLocalTime().isBefore(today.open()) && now.toLocalTime().isBefore(today.close()));
            m.put("chairs", chairsAt(s.getSalonId()));
            out.add(m);
        }
        out.sort(Comparator
                .comparing((Map<String, Object> m) -> (Double) m.get("distanceMiles"), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(m -> String.valueOf(m.get("name"))));
        return out;
    }

    /** Great-circle distance in miles. */
    static double milesBetween(double lat1, double lon1, double lat2, double lon2) {
        double r = 3958.8;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    // ------------------------------------------------------------------ salon schedule (manager)

    /** Weekly hours, chairs and the student daily limit. Everyone signed in can read them. */
    @Transactional(readOnly = true)
    public Map<String, Object> schedule(Long salonId) {
        UserPrincipal p = access.current();
        Long id = salonId != null ? salonId : p.getSalonId();
        if (id == null) throw new IllegalArgumentException("Pick a salon");
        Salon salon = salons.findById(id).orElseThrow(() -> new IllegalArgumentException("Salon not found"));
        SalonSchedule sch = schedules.findById(id).orElse(null);
        Map<java.time.DayOfWeek, SalonSchedule.Hours> week = SalonSchedule.parse(sch != null ? sch.getWeeklyHours() : null);
        List<Map<String, Object>> days = new ArrayList<>();
        for (java.time.DayOfWeek d : java.time.DayOfWeek.values()) {
            SalonSchedule.Hours h = week.get(d);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("day", d.name().substring(0, 3));
            m.put("closed", h == null);
            m.put("open", h != null ? h.open().toString() : null);
            m.put("close", h != null ? h.close().toString() : null);
            days.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", id);
        out.put("salonName", salon.getName());
        out.put("timeZone", zoneOf(id).getId());
        out.put("hours", days);
        out.put("chairs", chairsAt(id));
        out.put("studentDailyLimit", studentDailyLimit(id));
        out.put("cancelWindowHours", cancelWindowHours(id));
        out.put("updatedByName", sch != null ? sch.getUpdatedByName() : null);
        out.put("updatedAt", sch != null ? sch.getUpdatedAt() : null);
        return out;
    }

    public int studentDailyLimit(Long salonId) {
        if (salonId == null) return SalonSchedule.DEFAULT_STUDENT_DAILY_LIMIT;
        return schedules.findById(salonId).map(SalonSchedule::getStudentDailyLimit)
                .orElse(SalonSchedule.DEFAULT_STUDENT_DAILY_LIMIT);
    }

    /** Hours before a visit inside which a client cancellation counts as late (manager's setting). */
    public int cancelWindowHours(Long salonId) {
        if (salonId == null) return DEFAULT_CANCEL_WINDOW_HOURS;
        return schedules.findById(salonId).map(SalonSchedule::getCancelWindowHours)
                .orElse(DEFAULT_CANCEL_WINDOW_HOURS);
    }

    public record ScheduleInput(List<Map<String, Object>> hours, Integer chairs, Integer studentDailyLimit,
                                Integer cancelWindowHours) {}

    /** Manager of that salon, or an admin, sets hours / chairs / student limit. */
    @Transactional
    public Map<String, Object> saveSchedule(Long salonId, ScheduleInput in) {
        UserPrincipal p = access.current();
        Long id = salonId != null ? salonId : p.getSalonId();
        if (id == null) throw new IllegalArgumentException("Pick a salon");
        if (!isAdmin(p) && !(isManager(p) && Objects.equals(id, p.getSalonId()))) {
            throw new AccessDeniedException("Only this salon's manager or an admin can change its hours");
        }
        salons.findById(id).orElseThrow(() -> new IllegalArgumentException("Salon not found"));
        SalonSchedule sch = schedules.findById(id).orElseGet(() -> SalonSchedule.builder().salonId(id).build());

        if (in.hours() != null) {
            Map<java.time.DayOfWeek, SalonSchedule.Hours> week = SalonSchedule.parse(sch.getWeeklyHours());
            for (Map<String, Object> d : in.hours()) {
                java.time.DayOfWeek day = SalonSchedule.dayOf(String.valueOf(d.get("day")));
                if (day == null) throw new IllegalArgumentException("Unknown day: " + d.get("day"));
                if (Boolean.TRUE.equals(d.get("closed"))) {
                    week.put(day, null);
                    continue;
                }
                LocalTime open;
                LocalTime close;
                try {
                    open = LocalTime.parse(String.valueOf(d.get("open")));
                    close = LocalTime.parse(String.valueOf(d.get("close")));
                } catch (DateTimeException e) {
                    throw new IllegalArgumentException("Hours must look like 09:00 and 19:00");
                }
                if (!close.isAfter(open.plusMinutes(SLOT_MINUTES - 1))) {
                    throw new IllegalArgumentException(day.name().charAt(0) + day.name().substring(1, 3).toLowerCase()
                            + ": closing time must be after opening time");
                }
                if (open.getMinute() % SLOT_MINUTES != 0 || close.getMinute() % SLOT_MINUTES != 0) {
                    throw new IllegalArgumentException("Use times on the hour or half hour");
                }
                week.put(day, new SalonSchedule.Hours(open, close));
            }
            sch.setWeeklyHours(SalonSchedule.format(week));
        }
        if (in.studentDailyLimit() != null) {
            if (in.studentDailyLimit() < 0 || in.studentDailyLimit() > 20) {
                throw new IllegalArgumentException("Student limit must be between 0 and 20 consultations a day");
            }
            sch.setStudentDailyLimit(in.studentDailyLimit());
        }
        if (in.cancelWindowHours() != null) {
            if (in.cancelWindowHours() < 0 || in.cancelWindowHours() > 72) {
                throw new IllegalArgumentException("Cancellation window must be 0 to 72 hours");
            }
            sch.setCancelWindowHours(in.cancelWindowHours());
        }
        if (in.chairs() != null) {
            if (in.chairs() < 1 || in.chairs() > MAX_CHAIRS) {
                throw new IllegalArgumentException("Chairs must be between 1 and " + MAX_CHAIRS);
            }
            chairSettings.save(com.vela.entity.SalonChairSettings.builder().salonId(id).chairCount(in.chairs()).build());
        }
        sch.setUpdatedByName(p.getFullName());
        schedules.save(sch);
        return schedule(id);
    }

    // ------------------------------------------------------------------ stylist directory

    /** Who a client can book at a salon: active stylists (and managers who take chairs). Name and photo only. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> stylists(Long salonId) {
        UserPrincipal p = access.current();
        Long salon = salonId != null ? salonId : p.getSalonId();
        if (salon == null) return List.of();
        Map<Long, User> found = new LinkedHashMap<>();
        for (Role r : List.of(Role.ROLE_STYLIST, Role.ROLE_MANAGER)) {
            for (User u : users.findBySalonIdAndRole(salon, r)) {
                if (u.isActive()) found.putIfAbsent(u.getUserId(), u);
            }
        }
        return found.values().stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.getUserId());
            m.put("fullName", u.getFullName());
            m.put("avatarUrl", u.getAvatarUrl());
            m.put("licensed", u.isLicenseValid());
            return m;
        }).toList();
    }

    // ------------------------------------------------------------------ availability & booking

    /** Free start times for a service on a date (salon local time). stylistId null = "any stylist". */
    @Transactional(readOnly = true)
    public Map<String, Object> availability(Long serviceId, LocalDate date, Long stylistId, Long salonId) {
        UserPrincipal p = access.current();
        ServiceOffering s = services.findById(serviceId).orElseThrow(() -> new IllegalArgumentException("Service not found"));
        Long salon = salonId != null ? salonId : (s.getSalonId() != null ? s.getSalonId() : p.getSalonId());
        Map<String, Object> out = slotsFor(s, date, stylistId, salon);
        out.put("waitlistOpen", p.getUserId() != null && !isStaff(p) && salon != null
                && !date.isBefore(LocalDate.now(zoneOf(salon)))
                && !Boolean.TRUE.equals(out.get("closed")) && !Boolean.TRUE.equals(out.get("stylistOnLeave"))
                && fullDay(out));
        return out;
    }

    /** Free start times for a one-visit package (all its services back to back). */
    @Transactional(readOnly = true)
    public Map<String, Object> packageAvailability(Long packageId, LocalDate date, Long stylistId, Long salonId) {
        UserPrincipal p = access.current();
        ServiceOffering s = homeContent.bundleAsService(packageId, salonId);
        Long salon = s.getSalonId() != null ? s.getSalonId() : (salonId != null ? salonId : p.getSalonId());
        Map<String, Object> out = slotsFor(s, date, stylistId, salon);
        out.put("waitlistOpen", false);
        return out;
    }

    /** Every time still ahead is taken (and there were times ahead). */
    static boolean fullDay(Map<String, Object> slotsResult) {
        List<?> ahead = ((List<?>) slotsResult.get("slots")).stream()
                .filter(m -> !Boolean.TRUE.equals(((Map<?, ?>) m).get("past"))).toList();
        return !ahead.isEmpty() && ahead.stream().noneMatch(m -> Boolean.TRUE.equals(((Map<?, ?>) m).get("available")));
    }

    /** First free time in a slots result, or null. */
    static String firstFree(Map<String, Object> slotsResult) {
        return ((List<?>) slotsResult.get("slots")).stream()
                .map(m -> (Map<?, ?>) m)
                .filter(m -> Boolean.TRUE.equals(m.get("available")))
                .map(m -> String.valueOf(m.get("time")))
                .findFirst().orElse(null);
    }

    /** Times on a date for a service (and stylist), with what's free. Needs no signed-in user (used by jobs too). */
    Map<String, Object> slotsFor(ServiceOffering s, LocalDate date, Long stylistId, Long salon) {
        ZoneId zone = zoneOf(salon);
        LocalDateTime now = LocalDateTime.now(zone);
        Long stylist = s.getStylistId() != null ? s.getStylistId() : stylistId;
        List<Booking> taken = stylist != null ? bookings.findByStylistIdAndBookingDate(stylist, date) : List.of();
        List<Booking> salonDay = salon != null ? active(bookings.findBySalonIdAndBookingDate(salon, date)) : List.of();
        int chairs = chairsAt(salon);
        SalonSchedule.Hours hours = hoursFor(salon, date);
        boolean stylistOnLeave = stylistOnLeave(stylist, date);

        List<Map<String, Object>> slots = new ArrayList<>();
        if (hours != null && !stylistOnLeave) {
            // Count in minutes of the day: LocalTime wraps at midnight, so a late closing time
            // (e.g. 23:30) used to make this loop run forever.
            int openMin = hours.open().toSecondOfDay() / 60;
            int closeMin = hours.close().toSecondOfDay() / 60;
            for (int min = openMin; min + s.getDurationMinutes() <= closeMin; min += SLOT_MINUTES) {
                LocalTime start = LocalTime.ofSecondOfDay(min * 60L);
                LocalTime end = start.plusMinutes(s.getDurationMinutes());
                boolean past = LocalDateTime.of(date, start).isBefore(now);
                boolean clash = taken.stream().filter(b -> b.getStatus() != Booking.Status.CANCELLED)
                        .anyMatch(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())));
                int used = chairsInUse(salonDay, start, end);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("time", start.toString());
                m.put("available", !past && !clash && used < chairs);
                m.put("past", past);
                m.put("chairsFree", Math.max(0, chairs - used));
                slots.add(m);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", date.toString());
        out.put("timeZone", zone.getId());
        out.put("durationMinutes", s.getDurationMinutes());
        out.put("open", hours != null ? hours.open().toString() : null);
        out.put("close", hours != null ? hours.close().toString() : null);
        out.put("closed", hours == null);
        out.put("stylistOnLeave", stylistOnLeave);
        out.put("chairs", chairs);
        out.put("slots", slots);
        return out;
    }

    /** Opening hours on that date (salon's own weekly hours), or null when closed. */
    SalonSchedule.Hours hoursFor(Long salonId, LocalDate date) {
        String weekly = salonId == null ? null : schedules.findById(salonId).map(SalonSchedule::getWeeklyHours).orElse(null);
        return SalonSchedule.parse(weekly).get(date.getDayOfWeek());
    }

    /** Approved leave for this stylist covers the date. */
    boolean stylistOnLeave(Long stylistId, LocalDate date) {
        return stylistId != null && !leaves.overlapping(stylistId, date, date,
                List.of(com.vela.leave.LeaveRequest.Status.APPROVED)).isEmpty();
    }

    /** Chairs the salon can book at the same time (set by the manager). */
    int chairsAt(Long salonId) {
        if (salonId == null) return DEFAULT_CHAIRS;
        return chairSettings.findById(salonId).map(c -> c.getChairCount() == null ? DEFAULT_CHAIRS : c.getChairCount())
                .orElse(DEFAULT_CHAIRS);
    }

    private static List<Booking> active(List<Booking> list) {
        return list.stream().filter(b -> b.getStatus() != Booking.Status.CANCELLED).toList();
    }

    /** Most visits running at the same moment between start and end (each one holds a chair). */
    private static int chairsInUse(List<Booking> day, LocalTime start, LocalTime end) {
        List<Booking> overlapping = day.stream()
                .filter(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())))
                .toList();
        int peak = 0;
        // Peak occupancy can only change at a booking's start (or at our own start).
        List<LocalTime> points = new ArrayList<>();
        points.add(start);
        overlapping.forEach(b -> {
            if (b.getStartTime().isAfter(start)) points.add(b.getStartTime());
        });
        for (LocalTime t : points) {
            int n = (int) overlapping.stream()
                    .filter(b -> !b.getStartTime().isAfter(t) && b.getStartTime().plusMinutes(b.getDurationMinutes()).isAfter(t))
                    .count();
            peak = Math.max(peak, n);
        }
        return peak;
    }

    private static boolean overlaps(LocalTime aStart, LocalTime aEnd, LocalTime bStart, LocalTime bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    /**
     * rescheduleOf: the booking this one replaces (the old visit is cancelled once the new one is confirmed).
     * packageId: book a one-visit package (instead of serviceId). packagePurchaseId: use a visit of a prepaid package.
     */
    public record BookingInput(Long serviceId, LocalDate date, String startTime, Long stylistId, Long salonId,
                               String clientName, String clientPhone, String notes, String rescheduleOf,
                               Long packageId, Long packagePurchaseId, String clientEmail, String consultationId,
                               Boolean payAtStudio) {}

    @Transactional
    public Map<String, Object> book(BookingInput in) {
        UserPrincipal p = access.current();
        if (in.packageId() != null && in.packagePurchaseId() != null) throw new IllegalArgumentException("Choose one package");
        // A one-visit package books like one combined service (its services' time, the package price).
        ServiceOffering s = in.packageId() != null
                ? homeContent.bundleAsService(in.packageId(), in.salonId())
                : services.findById(in.serviceId() == null ? -1 : in.serviceId()).orElseThrow(() -> new IllegalArgumentException("Service not found"));
        if (!Boolean.TRUE.equals(s.getActive())) throw new IllegalArgumentException("This service is not available right now");
        if (in.date() == null || in.startTime() == null) throw new IllegalArgumentException("Pick a date and time");
        LocalTime start;
        try {
            start = LocalTime.parse(in.startTime().trim());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Time must look like 14:00");
        }
        LocalTime end = start.plusMinutes(s.getDurationMinutes());
        if (start.getMinute() % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("Pick one of the available times");
        }

        Long salonId = s.getSalonId() != null ? s.getSalonId() : (in.salonId() != null ? in.salonId() : p.getSalonId());
        SalonSchedule.Hours hours = hoursFor(salonId, in.date());
        if (hours == null) throw new IllegalArgumentException("The salon is closed that day");
        // Minutes of the day, so a visit running past midnight can't wrap around and look valid.
        if (start.isBefore(hours.open())
                || start.toSecondOfDay() / 60 + s.getDurationMinutes() > hours.close().toSecondOfDay() / 60) {
            throw new IllegalArgumentException("The salon is open " + hours.open() + " to " + hours.close() + " that day");
        }
        // Someone using the app as a Client books like any client (and pays the studio's deposit),
        // even if they also hold a staff role.
        boolean staff = isStaff(p) && p.getActiveRole() != Role.ROLE_CLIENT;
        if (!staff && !features.bookingOn(salonId)) {
            throw new IllegalArgumentException("Online booking isn't available right now. Please contact the studio.");
        }
        if (staff && !isAdmin(p) && !Objects.equals(salonId, p.getSalonId())) {
            throw new AccessDeniedException("Staff can only book for their own salon");
        }
        ZoneId zone = zoneOf(salonId);
        if (LocalDateTime.of(in.date(), start).isBefore(LocalDateTime.now(zone))) {
            throw new IllegalArgumentException("That time has already passed");
        }

        // Stylist
        Long stylistId = s.getStylistId() != null ? s.getStylistId() : in.stylistId();
        String stylistName = null;
        if (stylistId != null) {
            User st = users.findById(stylistId).orElseThrow(() -> new IllegalArgumentException("Stylist not found"));
            if (!st.hasRole(Role.ROLE_STYLIST) && !st.hasRole(Role.ROLE_MANAGER)) {
                throw new IllegalArgumentException(st.getFullName() + " does not take appointments");
            }
            Long stylistSalon = st.getSalon() != null ? st.getSalon().getSalonId() : null;
            if (salonId != null && !Objects.equals(stylistSalon, salonId)) {
                throw new IllegalArgumentException(st.getFullName() + " works at another salon");
            }
            stylistName = st.getFullName();
            if (stylistOnLeave(stylistId, in.date())) {
                throw new IllegalArgumentException(stylistName + " is on leave that day. Please pick another stylist or day.");
            }
            boolean clash = bookings.findByStylistIdAndBookingDate(stylistId, in.date()).stream()
                    .filter(b -> b.getStatus() != Booking.Status.CANCELLED)
                    .anyMatch(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())));
            if (clash) throw new BookingConflictException(stylistName + " is already booked at that time");
        }

        // Chairs: never more visits at once than the salon has chairs.
        if (salonId != null) {
            int chairs = chairsAt(salonId);
            if (chairsInUse(active(bookings.findBySalonIdAndBookingDate(salonId, in.date())), start, end) >= chairs) {
                throw new BookingConflictException("All " + chairs + " chair" + (chairs == 1 ? " is" : "s are")
                        + " booked at that time. Please pick another time.");
            }
        }

        // Client: staff can book for a client with an account (by email), or for a walk-in (name and phone).
        Long clientId;
        String clientName;
        String clientPhone;
        boolean byEmail = staff && in.clientEmail() != null && !in.clientEmail().isBlank();
        User forClient = byEmail ? users.findByEmail(in.clientEmail().trim().toLowerCase(Locale.ROOT)).orElse(null) : null;
        if (forClient != null) {
            clientId = forClient.getUserId();
            clientName = forClient.getFullName();
            clientPhone = in.clientPhone() != null && !in.clientPhone().isBlank() ? in.clientPhone() : forClient.getPhone();
        } else if (byEmail && (in.clientName() == null || in.clientName().isBlank())) {
            throw new IllegalArgumentException("Enter the client's name");
        } else if (staff && in.clientName() != null && !in.clientName().isBlank()) {
            clientId = null;
            clientName = in.clientName().trim();
            clientPhone = in.clientPhone();
        } else {
            User me = users.findById(p.getUserId()).orElseThrow();
            clientId = me.getUserId();
            clientName = me.getFullName();
            clientPhone = in.clientPhone() != null ? in.clientPhone() : me.getPhone();
        }

        Booking moving = null;
        if (in.rescheduleOf() != null && !in.rescheduleOf().isBlank()) {
            moving = bookings.findById(in.rescheduleOf().trim())
                    .orElseThrow(() -> new IllegalArgumentException("The visit you're moving wasn't found"));
            boolean mine = Objects.equals(moving.getClientUserId(), p.getUserId());
            boolean staffHere = isAdmin(p) || (staff && Objects.equals(moving.getSalonId(), p.getSalonId()));
            if (!mine && !staffHere) throw new AccessDeniedException("You can't move this visit");
            if (moving.getStatus() == Booking.Status.CANCELLED) throw new IllegalArgumentException("The visit you're moving was cancelled");
            if (moving.getStatus() == Booking.Status.COMPLETED) throw new IllegalArgumentException("A completed visit can't be moved");
        }

        String consultationId = null;
        if (in.consultationId() != null && !in.consultationId().isBlank()) {
            if (!staff) throw new AccessDeniedException("Only salon staff can book from a consultation");
            var c = consultations.findById(in.consultationId().trim())
                    .orElseThrow(() -> new IllegalArgumentException("Consultation not found"));
            if (!isAdmin(p) && !Objects.equals(c.getSalonId(), salonId)) {
                throw new AccessDeniedException("That consultation belongs to another salon");
            }
            consultationId = c.getId();
        }

        Salon salon = salonId != null ? salons.findById(salonId).orElse(null) : null;
        double listPrice = s.getDiscountPrice() != null ? s.getDiscountPrice() : s.getPrice();
        // Membership perks of the client the visit is for (platform-wide or this studio's).
        com.vela.billing.BillingService.Perks perks = clientId != null ? billing.perksFor(clientId, salonId)
                : com.vela.billing.BillingService.Perks.NONE;
        if (clientId != null && !staff
                && in.date().isAfter(LocalDate.now(zone).plusDays(CLIENT_BOOKING_DAYS + perks.bookAheadDays()))) {
            throw new IllegalArgumentException("You can book up to " + (CLIENT_BOOKING_DAYS + perks.bookAheadDays()) + " days ahead");
        }
        // Packages already have their own price, so the member discount is for single services.
        boolean memberDiscount = perks.discountPercent() > 0 && in.packageId() == null && in.packagePurchaseId() == null;
        double price = memberDiscount ? round2(listPrice * (100 - perks.discountPercent()) / 100.0) : listPrice;
        String packageName = in.packageId() != null ? s.getName() : null;
        if (in.packagePurchaseId() != null) {
            if (clientId == null) throw new IllegalArgumentException("Choose the client whose package this is");
            // Prepaid: nothing to pay now; one visit of the package is used.
            // Moving a prepaid visit to a new time keeps its visit (so it works even when it holds the last one).
            boolean sameVisit = moving != null && Objects.equals(moving.getPackagePurchaseId(), in.packagePurchaseId())
                    && Objects.equals(moving.getServiceId(), s.getId());
            packageName = sameVisit
                    ? packagePurchases.checkMovedVisit(in.packagePurchaseId(), clientId, s.getId(), salonId)
                    : packagePurchases.useCredit(in.packagePurchaseId(), clientId, s.getId(), salonId);
            price = 0;
        }
        // A client booking themselves pays the studio's deposit or full price, if the studio asks for it
        // (members whose plan waives the deposit pay at the studio instead).
        double due = clientId != null && !staff && !perks.waiveDeposit() && in.packagePurchaseId() == null
                ? studioPayments.amountFor(salonId, price) : 0;
        // The client chose to pay cash at the studio (when the studio allows it): no online payment now.
        boolean atStudio = due > 0 && Boolean.TRUE.equals(in.payAtStudio()) && studioPayments.cashAllowed(salonId);
        if (atStudio) due = 0;
        Booking b = bookings.save(Booking.builder()
                .id("BK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT))
                .serviceId(s.getId()).serviceName(s.getName()).price(price).durationMinutes(s.getDurationMinutes())
                .listPrice(memberDiscount ? listPrice : null)
                .rescheduledFrom(moving != null ? moving.getId() : null)
                .memberDiscountPercent(memberDiscount ? perks.discountPercent() : null)
                .packageId(in.packageId())
                .packagePurchaseId(in.packagePurchaseId())
                .packageName(packageName)
                .clientUserId(clientId).clientName(clientName).clientPhone(clientPhone)
                .salonId(salonId).salonName(salon != null ? salon.getName() : null)
                .stylistId(stylistId).stylistName(stylistName)
                .bookingDate(in.date()).startTime(start)
                .notes(in.notes() != null && in.notes().length() > 500 ? in.notes().substring(0, 500) : in.notes())
                .paymentStatus(due > 0 ? "PENDING" : atStudio ? "AT_STUDIO" : null).amountDue(due > 0 ? due : null)
                .consultationId(consultationId)
                .createdByUserId(p.getUserId()).build());

        if (due > 0) {
            // Confirmed (and announced) once the payment goes through; the time is held meanwhile.
            Map<String, Object> payment;
            try {
                payment = studioPayments.startCheckout(b);
            } catch (RuntimeException e) {
                bookings.delete(b);
                throw new IllegalArgumentException("We couldn't start the payment: " + e.getMessage());
            }
            Map<String, Object> out = bookingJson(b);
            out.put("payment", payment);
            return out;
        }
        announceBooking(b);
        return bookingJson(b);
    }

    /** Tells the client (with the waitlist cleanup) and the stylist about a confirmed booking. */
    @Transactional
    public void announceBooking(Booking b) {
        ServiceOffering s = b.getPackageId() != null ? null : services.findById(b.getServiceId()).orElse(null);
        String serviceName = s != null ? s.getName() : b.getServiceName();
        Long clientId = b.getClientUserId();
        String clientName = b.getClientName();
        Long stylistId = b.getStylistId();
        String when = whenText(b);
        if (clientId != null) {
            // A waitlist spot for this service and day is now fulfilled.
            waitlist.findByClientUserIdAndServiceIdAndDateAndStatusIn(clientId, b.getServiceId(), b.getBookingDate(),
                    List.of(WaitlistEntry.Status.WAITING, WaitlistEntry.Status.OFFERED)).forEach(w -> {
                w.setStatus(WaitlistEntry.Status.BOOKED);
                waitlist.save(w);
            });
        }
        String paid = "PAID".equals(b.getPaymentStatus()) && b.getAmountDue() != null
                ? String.format(java.util.Locale.US, " Paid $%.2f.", b.getAmountDue()) : "";
        Booking old = b.getRescheduledFrom() == null ? null : bookings.findById(b.getRescheduledFrom()).orElse(null);
        if (old != null) {
            String oldWhen = whenText(old);
            // The old time is freed now that the new one is confirmed (a paid reschedule waits for the payment).
            if (old.getStatus() != Booking.Status.CANCELLED && old.getStatus() != Booking.Status.COMPLETED) {
                boolean visitMoved = old.getPackagePurchaseId() != null && Objects.equals(old.getPackagePurchaseId(), b.getPackagePurchaseId())
                        && Objects.equals(old.getServiceId(), b.getServiceId());
                if (old.getPackagePurchaseId() != null && !visitMoved) packagePurchases.restoreCredit(old.getPackagePurchaseId(), old.getServiceId());
                old.setStatus(Booking.Status.CANCELLED);
                old.setCancelledAt(LocalDateTime.now());
                old.setCancelledByUserId(b.getCreatedByUserId());
                bookings.save(old);
                offerOpening(old);
            }
            if (clientId != null) {
                notifier.inbox(clientId, "BOOKING", "Booking rescheduled",
                        serviceName + " at " + nz(b.getSalonName(), "the salon") + " moved from " + oldWhen + " to " + when + "." + paid,
                        "bookings");
            }
            notifyStylistsOfMove(old, b, serviceName, clientName, oldWhen, when);
            return;
        }
        if (clientId != null) {
            notifier.inbox(clientId, "BOOKING", "Booking confirmed",
                    serviceName + " at " + nz(b.getSalonName(), "the salon") + ", " + when + "." + paid, "bookings");
        }
        if (stylistId != null && !Objects.equals(stylistId, b.getCreatedByUserId())) {
            notifier.inbox(stylistId, "BOOKING", "New booking",
                    clientName + " booked " + serviceName + " for " + when + ".", "calendar");
        }
    }

    /** A moved visit: the stylist(s) hear about it once (old and new stylist, when they differ). */
    private void notifyStylistsOfMove(Booking old, Booking b, String serviceName, String clientName, String oldWhen, String when) {
        Long actor = b.getCreatedByUserId();
        Long newStylist = b.getStylistId();
        Long oldStylist = old.getStylistId();
        if (newStylist != null && !Objects.equals(newStylist, actor)) {
            notifier.inbox(newStylist, "BOOKING", "Visit moved",
                    clientName + " moved " + serviceName + " from " + oldWhen + " to " + when + ".", "calendar");
        }
        if (oldStylist != null && !Objects.equals(oldStylist, newStylist) && !Objects.equals(oldStylist, actor)) {
            notifier.inbox(oldStylist, "BOOKING", "Visit moved",
                    clientName + " moved " + serviceName + " on " + oldWhen + " to another stylist.", "calendar");
        }
    }

    /** "Tue, Nov 10 at 2:00 PM" (salon's local time). */
    public static String whenText(Booking b) {
        return whenText(b.getBookingDate(), b.getStartTime());
    }

    static String whenText(LocalDate date, LocalTime time) {
        String day = date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
                + ", " + date.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.US) + " " + date.getDayOfMonth();
        return time == null ? day : day + " at " + time.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US));
    }

    private static String nz(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myBookings() {
        UserPrincipal p = access.current();
        return bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(p.getUserId()).stream()
                .map(this::bookingJson).toList();
    }

    /** Staff calendar: a manager/stylist sees their salon, an admin every salon (or one by salonId). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> salonBookings(LocalDate from, LocalDate to, Long salonId, boolean mineOnly) {
        UserPrincipal p = access.current();
        if (!isStaff(p)) throw new AccessDeniedException("Only salon staff can see the salon calendar");
        LocalDate f = from != null ? from : LocalDate.now(zoneOf(p.getSalonId()));
        LocalDate t = to != null ? to : f;
        if (t.isBefore(f) || f.plusDays(92).isBefore(t)) throw new IllegalArgumentException("Pick a range of up to 3 months");
        List<Booking> list;
        if (isAdmin(p) && (salonId == null || p.getSalonId() == null)) {
            list = salonId == null ? bookings.findByBookingDateBetweenOrderByBookingDateAscStartTimeAsc(f, t)
                    : bookings.findBySalonIdAndBookingDateBetweenOrderByBookingDateAscStartTimeAsc(salonId, f, t);
        } else {
            list = bookings.findBySalonIdAndBookingDateBetweenOrderByBookingDateAscStartTimeAsc(p.getSalonId(), f, t);
        }
        Map<Long, long[]> history = new HashMap<>();
        return list.stream()
                .filter(b -> !mineOnly || Objects.equals(b.getStylistId(), p.getUserId()))
                .map(b -> {
                    Map<String, Object> m = bookingJson(b);
                    // Staff see the client's record: past no-shows and late cancellations.
                    if (b.getClientUserId() != null) {
                        long[] h = history.computeIfAbsent(b.getClientUserId(), id -> new long[]{
                                bookings.countByClientUserIdAndNoShowTrue(id), bookings.countByClientUserIdAndLateCancelTrue(id)});
                        m.put("clientNoShows", h[0]);
                        m.put("clientLateCancels", h[1]);
                    }
                    return m;
                }).toList();
    }

    /** Staff record a cash payment taken at the studio. Confirms a booking that was waiting for an online payment. */
    @Transactional
    public Map<String, Object> markPaidCash(String bookingId, Double amount) {
        UserPrincipal p = access.current();
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        boolean salonStaff = isAdmin(p) || ((isManager(p) || isStylist(p)) && Objects.equals(b.getSalonId(), p.getSalonId()));
        if (!salonStaff) throw new AccessDeniedException("Only salon staff can record a payment");
        if (b.getStatus() == Booking.Status.CANCELLED) throw new IllegalArgumentException("This booking was cancelled");
        if (amount == null || amount <= 0 || amount > 100_000) throw new IllegalArgumentException("Enter the cash amount received");
        if (b.getCashAmount() != null) throw new IllegalArgumentException("Cash was already recorded for this booking");
        double paidSoFar = b.getPaidAmount() != null ? b.getPaidAmount() : b.getAmountDue() == null ? 0 : b.getAmountDue();
        // A deposit paid online: the rest is taken in cash at the studio.
        boolean balance = "PAID".equals(b.getPaymentStatus()) && "CARD".equals(b.getPaymentMethod())
                && paidSoFar < (b.getPrice() == null ? 0 : b.getPrice()) - 0.005;
        if ("PAID".equals(b.getPaymentStatus()) && !balance) throw new IllegalArgumentException("This booking is already paid");
        boolean waitingOnline = "PENDING".equals(b.getPaymentStatus());
        b.setCashAmount(round2(amount));
        if (balance) {
            b.setPaidAmount(round2(paidSoFar + amount));
            b.setPaidByUserId(p.getUserId());
            return bookingJson(bookings.save(b));
        }
        b.setPaymentStatus("PAID");
        b.setPaymentMethod("CASH");
        b.setPaidAmount(round2(amount));
        if (b.getAmountDue() == null) b.setAmountDue(round2(amount));
        b.setPaidAt(LocalDateTime.now());
        b.setPaidByUserId(p.getUserId());
        b.setPaymentExpiresAt(null);
        Booking saved = bookings.save(b);
        if (waitingOnline) announceBooking(saved); // it was only held until now
        return bookingJson(saved);
    }

    @Transactional
    public Map<String, Object> setStatus(String bookingId, Booking.Status status) {
        return setStatus(bookingId, status, false);
    }

    /**
     * Change a booking's status. A client cancelling inside the salon's cancellation window is marked
     * as a late cancellation (not when they are moving the visit to a new time: {@code reschedule}).
     */
    @Transactional
    public Map<String, Object> setStatus(String bookingId, Booking.Status status, boolean reschedule) {
        UserPrincipal p = access.current();
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        boolean ownClient = Objects.equals(b.getClientUserId(), p.getUserId());
        boolean salonStaff = isAdmin(p) || ((isManager(p) || isStylist(p)) && Objects.equals(b.getSalonId(), p.getSalonId()));
        Booking.Status before = b.getStatus();
        if (status == Booking.Status.CANCELLED) {
            if (!ownClient && !salonStaff) throw new AccessDeniedException("You can't cancel this booking");
            if (before == Booking.Status.COMPLETED) throw new IllegalArgumentException("A completed visit can't be cancelled");
            if (before == Booking.Status.CANCELLED) return bookingJson(b);
            b.setCancelledAt(LocalDateTime.now());
            b.setCancelledByUserId(p.getUserId());
            if (ownClient && !salonStaff && !reschedule && insideCancelWindow(b)) b.setLateCancel(true);
            if (b.getPackagePurchaseId() != null) packagePurchases.restoreCredit(b.getPackagePurchaseId(), b.getServiceId());
        } else {
            if (!salonStaff) throw new AccessDeniedException("Only salon staff can update a booking");
            if (before == Booking.Status.CANCELLED) throw new IllegalArgumentException("This booking was cancelled");
        }
        b.setStatus(status);
        Booking saved = bookings.save(b);

        String when = whenText(saved);
        if (status == Booking.Status.CANCELLED) {
            if (ownClient && saved.getStylistId() != null && !Objects.equals(saved.getStylistId(), p.getUserId())) {
                notifier.inbox(saved.getStylistId(), "BOOKING", reschedule ? "Visit moved" : "Booking cancelled",
                        saved.getClientName() + (reschedule ? " moved " : " cancelled ") + saved.getServiceName()
                                + " on " + when + (saved.isLateCancel() ? " (late cancellation)." : "."), "calendar");
            }
            if (ownClient && !reschedule) {
                notifier.inbox(saved.getClientUserId(), "BOOKING", "Booking cancelled",
                        "You cancelled " + saved.getServiceName() + " at " + nz(saved.getSalonName(), "the salon") + " on " + when + "."
                                + (saved.isLateCancel() ? " This was inside the studio's cancellation window, so it counts as a late cancellation." : ""),
                        "bookings");
            }
            if (!ownClient && saved.getClientUserId() != null) {
                notifier.send(saved.getClientUserId(), "BOOKING", "Your visit was cancelled",
                        "The salon cancelled your " + saved.getServiceName() + " on " + when + ". Open Bookings to pick a new time.",
                        "bookings", com.vela.notify.Notifier.Text.REMINDER,
                        nz(saved.getSalonName(), "The salon") + " cancelled your " + saved.getServiceName() + " on " + when
                                + ". Open the app to pick a new time.");
            }
            offerOpening(saved);
        } else if (status == Booking.Status.COMPLETED && before != Booking.Status.COMPLETED && saved.getClientUserId() != null) {
            notifier.inbox(saved.getClientUserId(), "BOOKING", "Thanks for visiting",
                    "How was your " + saved.getServiceName() + "? Rate your visit in Bookings.", "bookings");
        }
        return bookingJson(saved);
    }

    /** True when the visit starts within the salon's cancellation window from now. */
    boolean insideCancelWindow(Booking b) {
        int hours = cancelWindowHours(b.getSalonId());
        if (hours <= 0) return false;
        ZonedDateTime start = ZonedDateTime.of(b.getBookingDate(), b.getStartTime(), zoneOf(b.getSalonId()));
        return Duration.between(ZonedDateTime.now(start.getZone()), start).toMinutes() < hours * 60L;
    }

    /**
     * Staff mark that the client didn't come (after the start time), or undo that the same day.
     * A no-show frees nothing (the time has passed), so the waitlist is not told.
     */
    @Transactional
    public Map<String, Object> markNoShow(String bookingId, boolean noShow) {
        UserPrincipal p = access.current();
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        boolean salonStaff = isAdmin(p) || ((isManager(p) || isStylist(p)) && Objects.equals(b.getSalonId(), p.getSalonId()));
        if (!salonStaff) throw new AccessDeniedException("Only salon staff can mark a no-show");
        ZoneId zone = zoneOf(b.getSalonId());
        LocalDateTime now = LocalDateTime.now(zone);
        if (noShow) {
            if (b.getStatus() != Booking.Status.CONFIRMED) {
                throw new IllegalArgumentException("Only a confirmed visit that hasn't started can be a no-show");
            }
            if (LocalDateTime.of(b.getBookingDate(), b.getStartTime()).isAfter(now)) {
                throw new IllegalArgumentException("You can mark a no-show once the visit's start time has passed");
            }
            b.setStatus(Booking.Status.CANCELLED);
            b.setNoShow(true);
            b.setCancelledAt(LocalDateTime.now());
            b.setCancelledByUserId(p.getUserId());
            Booking saved = bookings.save(b);
            if (saved.getClientUserId() != null) {
                notifier.inbox(saved.getClientUserId(), "BOOKING", "We missed you",
                        "You were booked for " + saved.getServiceName() + " on " + whenText(saved)
                                + ". Book a new time whenever suits you.", "book");
            }
            return bookingJson(saved);
        }
        if (!b.isNoShow()) throw new IllegalArgumentException("This visit isn't marked as a no-show");
        if (!b.getBookingDate().equals(now.toLocalDate())) {
            throw new IllegalArgumentException("A no-show can only be undone on the day of the visit");
        }
        b.setNoShow(false);
        b.setStatus(Booking.Status.CONFIRMED);
        b.setCancelledAt(null);
        b.setCancelledByUserId(null);
        return bookingJson(bookings.save(b));
    }

    // ------------------------------------------------------------------ waitlist

    public record WaitlistInput(Long serviceId, LocalDate date, Long stylistId, Long salonId) {}

    /** A client joins the waitlist for a full day. */
    @Transactional
    public Map<String, Object> joinWaitlist(WaitlistInput in) {
        UserPrincipal p = access.current();
        if (isStaff(p)) throw new AccessDeniedException("The waitlist is for clients booking their own visits");
        if (in.serviceId() == null || in.date() == null) throw new IllegalArgumentException("Pick a service and a day");
        ServiceOffering s = services.findById(in.serviceId()).orElseThrow(() -> new IllegalArgumentException("Service not found"));
        Long salonId = s.getSalonId() != null ? s.getSalonId() : in.salonId();
        if (salonId == null) throw new IllegalArgumentException("Pick a salon");
        Salon salon = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Salon not found"));
        if (in.date().isBefore(LocalDate.now(zoneOf(salonId)))) throw new IllegalArgumentException("That day has already passed");
        if (in.date().isAfter(LocalDate.now(zoneOf(salonId)).plusDays(90))) {
            throw new IllegalArgumentException("You can join the waitlist up to 90 days ahead");
        }
        Long stylistId = s.getStylistId() != null ? s.getStylistId() : in.stylistId();
        List<WaitlistEntry.Status> open = List.of(WaitlistEntry.Status.WAITING, WaitlistEntry.Status.OFFERED);
        boolean already = waitlist.findByClientUserIdAndServiceIdAndDateAndStatusIn(p.getUserId(), s.getId(), in.date(), open)
                .stream().anyMatch(w -> Objects.equals(w.getStylistId(), stylistId));
        if (already) throw new IllegalArgumentException("You're already on the waitlist for that day");
        if (waitlist.countByClientUserIdAndStatusInAndDateGreaterThanEqual(p.getUserId(), open, LocalDate.now(zoneOf(salonId)))
                >= MAX_WAITLIST_PER_CLIENT) {
            throw new IllegalArgumentException("You can be on " + MAX_WAITLIST_PER_CLIENT + " waitlists at a time. Leave one first.");
        }
        Map<String, Object> slots = slotsFor(s, in.date(), stylistId, salonId);
        if (firstFree(slots) != null) throw new IllegalArgumentException("There are free times that day. Pick one to book.");
        String stylistName = stylistId == null ? null : users.findById(stylistId).map(User::getFullName).orElse(null);
        User me = users.findById(p.getUserId()).orElseThrow();
        WaitlistEntry w = waitlist.save(WaitlistEntry.builder()
                .clientUserId(me.getUserId()).clientName(me.getFullName())
                .salonId(salonId).salonName(salon.getName())
                .serviceId(s.getId()).serviceName(s.getName())
                .stylistId(stylistId).stylistName(stylistName)
                .date(in.date()).build());
        return waitlistJson(w);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myWaitlist() {
        UserPrincipal p = access.current();
        return waitlist.findByClientUserIdOrderByDateAscCreatedAtAsc(p.getUserId()).stream()
                .filter(WaitlistEntry::isOpen).map(this::waitlistJson).toList();
    }

    @Transactional
    public Map<String, Object> leaveWaitlist(Long id) {
        UserPrincipal p = access.current();
        WaitlistEntry w = waitlist.findById(id).orElseThrow(() -> new IllegalArgumentException("Waitlist spot not found"));
        if (!Objects.equals(w.getClientUserId(), p.getUserId())) throw new AccessDeniedException("This isn't your waitlist spot");
        w.setStatus(WaitlistEntry.Status.LEFT);
        return waitlistJson(waitlist.save(w));
    }

    /** Staff: who is waiting at their salon on a day. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> salonWaitlist(LocalDate date, Long salonId) {
        UserPrincipal p = access.current();
        if (!isStaff(p)) throw new AccessDeniedException("Only salon staff can see the waitlist");
        Long salon = isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) return List.of();
        LocalDate d = date != null ? date : LocalDate.now(zoneOf(salon));
        return waitlist.findBySalonIdAndDateAndStatusInOrderByCreatedAtAsc(salon, d,
                List.of(WaitlistEntry.Status.WAITING, WaitlistEntry.Status.OFFERED)).stream().map(this::waitlistJson).toList();
    }

    /**
     * A booking was cancelled: tell the people waiting for that day whose service now fits.
     * Everyone who fits is told (first to book gets it); someone told in the last 30 minutes isn't told again.
     */
    void offerOpening(Booking cancelled) {
        if (cancelled.getSalonId() == null) return;
        ZoneId zone = zoneOf(cancelled.getSalonId());
        if (cancelled.getBookingDate().isBefore(LocalDate.now(zone))) return;
        List<WaitlistEntry> waiting = waitlist.findBySalonIdAndDateAndStatusInOrderByCreatedAtAsc(cancelled.getSalonId(),
                cancelled.getBookingDate(), List.of(WaitlistEntry.Status.WAITING, WaitlistEntry.Status.OFFERED));
        for (WaitlistEntry w : waiting) {
            if (w.getOfferedAt() != null && w.getOfferedAt().isAfter(LocalDateTime.now().minusMinutes(30))) continue;
            ServiceOffering s = services.findById(w.getServiceId()).orElse(null);
            if (s == null || !Boolean.TRUE.equals(s.getActive())) continue;
            String free = firstFree(slotsFor(s, w.getDate(), w.getStylistId(), w.getSalonId()));
            if (free == null) continue;
            w.setStatus(WaitlistEntry.Status.OFFERED);
            w.setOfferedAt(LocalDateTime.now());
            w.setOfferedTime(free);
            waitlist.save(w);
            String when = whenText(w.getDate(), LocalTime.parse(free));
            notifier.send(w.getClientUserId(), "WAITLIST", "A time opened up",
                    w.getServiceName() + " at " + nz(w.getSalonName(), "the salon") + ": " + when
                            + " is free now. Book it before someone else does.", "book",
                    com.vela.notify.Notifier.Text.REMINDER,
                    "A time opened up for " + w.getServiceName() + ": " + when + ". Open the app to book it.");
        }
    }

    private Map<String, Object> waitlistJson(WaitlistEntry w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", w.getId());
        m.put("serviceId", w.getServiceId());
        m.put("serviceName", w.getServiceName());
        m.put("salonId", w.getSalonId());
        m.put("salonName", w.getSalonName());
        m.put("stylistId", w.getStylistId());
        m.put("stylistName", w.getStylistName());
        m.put("clientName", w.getClientName());
        m.put("date", w.getDate().toString());
        m.put("status", w.getStatus());
        m.put("offeredTime", w.getOfferedTime());
        m.put("offeredAt", w.getOfferedAt());
        m.put("createdAt", w.getCreatedAt());
        return m;
    }

    // ------------------------------------------------------------------ reviews

    @Transactional(readOnly = true)
    public List<Map<String, Object>> reviewsFor(Long serviceId) {
        return reviews.findByServiceIdOrderByCreatedAtDesc(serviceId).stream().map(this::reviewJson).toList();
    }

    @Transactional
    public Map<String, Object> addReview(String bookingId, Integer rating, String text) {
        UserPrincipal p = access.current();
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (!features.reviewsOn(b.getSalonId())) throw new IllegalArgumentException("Reviews aren't available right now.");
        if (!Objects.equals(b.getClientUserId(), p.getUserId())) throw new AccessDeniedException("You can only review your own visits");
        if (b.getStatus() != Booking.Status.COMPLETED) throw new IllegalArgumentException("You can review a visit after it is completed");
        if (reviews.existsByBookingId(bookingId)) throw new IllegalArgumentException("You already reviewed this visit");
        if (rating == null || rating < 1 || rating > 5) throw new IllegalArgumentException("Rating must be 1 to 5 stars");
        return reviewJson(reviews.save(ServiceReview.builder()
                .serviceId(b.getServiceId()).serviceName(b.getServiceName()).bookingId(bookingId)
                .clientUserId(p.getUserId()).clientName(firstNameAndInitial(b.getClientName()))
                .rating(rating).text(text != null ? text.trim() : null)
                .serviceDate(b.getBookingDate()).stylistName(b.getStylistName()).salonName(b.getSalonName()).build()));
    }

    @Transactional
    public Map<String, Object> markHelpful(Long reviewId) {
        access.current();
        ServiceReview r = reviews.findById(reviewId).orElseThrow(() -> new IllegalArgumentException("Review not found"));
        r.setHelpfulVotes(r.getHelpfulVotes() + 1);
        return reviewJson(reviews.save(r));
    }

    /** Public review name: "Ava T." (privacy). */
    private static String firstNameAndInitial(String full) {
        if (full == null || full.isBlank()) return "Client";
        String[] parts = full.trim().split("\\s+");
        return parts.length == 1 ? parts[0] : parts[0] + " " + parts[parts.length - 1].charAt(0) + ".";
    }

    // ------------------------------------------------------------------ JSON

    private Map<String, Object> categoryJson(ServiceCategory c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("description", c.getDescription());
        m.put("iconName", c.getIconName());
        m.put("displayOrder", c.getDisplayOrder());
        m.put("active", c.getActive());
        m.put("createdAt", c.getCreatedAt());
        return m;
    }

    private Map<String, Object> serviceJson(ServiceOffering s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("name", s.getName());
        m.put("category", s.getCategory());
        m.put("description", s.getDescription());
        m.put("price", s.getPrice());
        m.put("discountPrice", s.getDiscountPrice());
        m.put("durationMinutes", s.getDurationMinutes());
        m.put("targetAudience", s.getTargetAudience());
        m.put("salonId", s.getSalonId());
        m.put("stylistId", s.getStylistId());
        m.put("stylistName", s.getStylistName());
        m.put("createdByRole", s.getCreatedByRole());
        m.put("imageUrl", s.getImageUrl());
        m.put("rebookWeeks", s.getRebookWeeks());
        List<Object[]> rating = reviews.ratingOf(s.getId());
        Object[] r = rating.isEmpty() ? new Object[]{null, 0L} : rating.get(0);
        m.put("rating", r[0] == null ? null : Math.round(((Number) r[0]).doubleValue() * 10.0) / 10.0);
        m.put("reviewCount", r[1] == null ? 0 : ((Number) r[1]).intValue());
        if (s.getSalonId() != null) {
            salons.findById(s.getSalonId()).ifPresent(sal -> m.put("salonName", sal.getName()));
        }
        m.put("active", s.getActive());
        m.put("popular", s.getPopular());
        m.put("featured", s.getFeatured());
        m.put("tags", s.getTags() == null || s.getTags().isBlank() ? List.of() : List.of(s.getTags().split(",")));
        m.put("createdAt", s.getCreatedAt());
        return m;
    }

    private Map<String, Object> bookingJson(Booking b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId());
        m.put("consultationId", b.getConsultationId());
        m.put("serviceId", b.getServiceId());
        m.put("serviceName", b.getServiceName());
        m.put("price", b.getPrice());
        m.put("listPrice", b.getListPrice());
        m.put("packageId", b.getPackageId());
        m.put("packagePurchaseId", b.getPackagePurchaseId());
        m.put("packageName", b.getPackageName());
        m.put("memberDiscountPercent", b.getMemberDiscountPercent());
        m.put("durationMinutes", b.getDurationMinutes());
        m.put("clientName", b.getClientName());
        m.put("clientPhone", b.getClientPhone());
        m.put("salonId", b.getSalonId());
        m.put("salonName", b.getSalonName());
        m.put("stylistId", b.getStylistId());
        m.put("stylistName", b.getStylistName());
        m.put("bookingDate", b.getBookingDate().toString());
        m.put("startTime", b.getStartTime().toString());
        m.put("endTime", b.getStartTime().plusMinutes(b.getDurationMinutes()).toString());
        ZoneId zone = zoneOf(b.getSalonId());
        m.put("timeZone", zone.getId());
        // Exact moment (UTC) so phones in any time zone can tell upcoming from past.
        m.put("startsAt", ZonedDateTime.of(b.getBookingDate(), b.getStartTime(), zone).toInstant().toString());
        m.put("notes", b.getNotes());
        m.put("status", b.getStatus());
        m.put("noShow", b.isNoShow());
        m.put("lateCancel", b.isLateCancel());
        m.put("cancelledAt", b.getCancelledAt());
        m.put("paymentStatus", b.getPaymentStatus());
        m.put("amountDue", b.getAmountDue());
        m.put("paidAt", b.getPaidAt());
        m.put("paymentMethod", b.getPaymentMethod());
        m.put("paidAmount", b.getPaidAmount());
        m.put("cashAmount", b.getCashAmount());
        m.put("paymentExpiresAt", b.getPaymentExpiresAt());
        int window = cancelWindowHours(b.getSalonId());
        m.put("cancelWindowHours", window);
        // Cancelling right now would count as late (shown to the client before they confirm).
        m.put("lateCancelNow", b.getStatus() == Booking.Status.CONFIRMED && insideCancelWindow(b));
        m.put("reviewed", reviews.existsByBookingId(b.getId()));
        m.put("createdAt", b.getCreatedAt());
        return m;
    }

    private Map<String, Object> reviewJson(ServiceReview r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("serviceId", r.getServiceId());
        m.put("serviceName", r.getServiceName());
        m.put("clientName", r.getClientName());
        m.put("rating", r.getRating());
        m.put("reviewText", r.getText());
        m.put("serviceDate", r.getServiceDate() != null ? r.getServiceDate().toString() : null);
        m.put("stylistName", r.getStylistName());
        m.put("salonName", r.getSalonName());
        m.put("isVerifiedClient", true);
        m.put("helpfulVotes", r.getHelpfulVotes());
        m.put("createdAt", r.getCreatedAt());
        return m;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** Someone else already has that slot: HTTP 409. */
    public static class BookingConflictException extends RuntimeException {
        public BookingConflictException(String message) {
            super(message);
        }
    }
}
