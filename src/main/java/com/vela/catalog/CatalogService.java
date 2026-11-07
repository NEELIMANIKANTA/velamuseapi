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

    static final LocalTime OPEN = LocalTime.of(9, 0);
    static final LocalTime CLOSE = LocalTime.of(19, 0);
    static final int SLOT_MINUTES = 30;

    private final ServiceCategoryRepository categories;
    private final ServiceOfferingRepository services;
    private final BookingRepository bookings;
    private final ServiceReviewRepository reviews;
    private final SalonRepository salons;
    private final UserRepository users;
    private final AccessRules access;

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

    private ZoneId zoneOf(Long salonId) {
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
                            "Restorative treatment for chemically stressed hair; improves strength and elasticity.")));
            log.info("Seeded the default service menu");
        }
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
                               String imageUrl, Boolean active, Boolean popular, Boolean featured, List<String> tags) {}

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
        s.setImageUrl(in.imageUrl());
        if (in.active() != null) s.setActive(in.active());
        if (in.popular() != null) s.setPopular(in.popular());
        if (in.featured() != null) s.setFeatured(in.featured());
        s.setTags(in.tags() != null ? String.join(",", in.tags()) : null);
        return serviceJson(services.save(s));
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
        ZoneId zone = zoneOf(salon);
        LocalDateTime now = LocalDateTime.now(zone);
        Long stylist = s.getStylistId() != null ? s.getStylistId() : stylistId;
        List<Booking> taken = stylist != null ? bookings.findByStylistIdAndBookingDate(stylist, date) : List.of();

        List<Map<String, Object>> slots = new ArrayList<>();
        for (LocalTime t = OPEN; !t.plusMinutes(s.getDurationMinutes()).isAfter(CLOSE); t = t.plusMinutes(SLOT_MINUTES)) {
            LocalTime start = t;
            LocalTime end = t.plusMinutes(s.getDurationMinutes());
            boolean past = LocalDateTime.of(date, start).isBefore(now);
            boolean clash = taken.stream().filter(b -> b.getStatus() != Booking.Status.CANCELLED)
                    .anyMatch(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", start.toString());
            m.put("available", !past && !clash);
            slots.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", date.toString());
        out.put("timeZone", zone.getId());
        out.put("durationMinutes", s.getDurationMinutes());
        out.put("slots", slots);
        return out;
    }

    private static boolean overlaps(LocalTime aStart, LocalTime aEnd, LocalTime bStart, LocalTime bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    public record BookingInput(Long serviceId, LocalDate date, String startTime, Long stylistId, Long salonId,
                               String clientName, String clientPhone, String notes) {}

    @Transactional
    public Map<String, Object> book(BookingInput in) {
        UserPrincipal p = access.current();
        ServiceOffering s = services.findById(in.serviceId()).orElseThrow(() -> new IllegalArgumentException("Service not found"));
        if (!Boolean.TRUE.equals(s.getActive())) throw new IllegalArgumentException("This service is not available right now");
        if (in.date() == null || in.startTime() == null) throw new IllegalArgumentException("Pick a date and time");
        LocalTime start;
        try {
            start = LocalTime.parse(in.startTime().trim());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Time must look like 14:00");
        }
        LocalTime end = start.plusMinutes(s.getDurationMinutes());
        if (start.isBefore(OPEN) || end.isAfter(CLOSE) || start.getMinute() % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("Pick one of the available times");
        }

        Long salonId = s.getSalonId() != null ? s.getSalonId() : (in.salonId() != null ? in.salonId() : p.getSalonId());
        boolean staff = isStaff(p);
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
            boolean clash = bookings.findByStylistIdAndBookingDate(stylistId, in.date()).stream()
                    .filter(b -> b.getStatus() != Booking.Status.CANCELLED)
                    .anyMatch(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())));
            if (clash) throw new BookingConflictException(stylistName + " is already booked at that time");
        }

        // Client
        Long clientId;
        String clientName;
        String clientPhone;
        if (staff && in.clientName() != null && !in.clientName().isBlank()) {
            clientId = null;
            clientName = in.clientName().trim();
            clientPhone = in.clientPhone();
        } else {
            User me = users.findById(p.getUserId()).orElseThrow();
            clientId = me.getUserId();
            clientName = me.getFullName();
            clientPhone = in.clientPhone() != null ? in.clientPhone() : me.getPhone();
        }

        Salon salon = salonId != null ? salons.findById(salonId).orElse(null) : null;
        double price = s.getDiscountPrice() != null ? s.getDiscountPrice() : s.getPrice();
        Booking b = bookings.save(Booking.builder()
                .id("BK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT))
                .serviceId(s.getId()).serviceName(s.getName()).price(price).durationMinutes(s.getDurationMinutes())
                .clientUserId(clientId).clientName(clientName).clientPhone(clientPhone)
                .salonId(salonId).salonName(salon != null ? salon.getName() : null)
                .stylistId(stylistId).stylistName(stylistName)
                .bookingDate(in.date()).startTime(start)
                .notes(in.notes() != null && in.notes().length() > 500 ? in.notes().substring(0, 500) : in.notes())
                .createdByUserId(p.getUserId()).build());
        return bookingJson(b);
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
        return list.stream()
                .filter(b -> !mineOnly || Objects.equals(b.getStylistId(), p.getUserId()))
                .map(this::bookingJson).toList();
    }

    @Transactional
    public Map<String, Object> setStatus(String bookingId, Booking.Status status) {
        UserPrincipal p = access.current();
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        boolean ownClient = Objects.equals(b.getClientUserId(), p.getUserId());
        boolean salonStaff = isAdmin(p) || ((isManager(p) || isStylist(p)) && Objects.equals(b.getSalonId(), p.getSalonId()));
        if (status == Booking.Status.CANCELLED) {
            if (!ownClient && !salonStaff) throw new AccessDeniedException("You can't cancel this booking");
            if (b.getStatus() == Booking.Status.COMPLETED) throw new IllegalArgumentException("A completed visit can't be cancelled");
        } else {
            if (!salonStaff) throw new AccessDeniedException("Only salon staff can update a booking");
            if (b.getStatus() == Booking.Status.CANCELLED) throw new IllegalArgumentException("This booking was cancelled");
        }
        b.setStatus(status);
        return bookingJson(bookings.save(b));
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
        m.put("serviceId", b.getServiceId());
        m.put("serviceName", b.getServiceName());
        m.put("price", b.getPrice());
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
