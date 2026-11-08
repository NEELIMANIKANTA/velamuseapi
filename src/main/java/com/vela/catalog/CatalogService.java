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
        s.setImageUrl(cleanImageUrl(in.imageUrl()));
        if (in.active() != null) s.setActive(in.active());
        if (in.popular() != null) s.setPopular(in.popular());
        if (in.featured() != null) s.setFeatured(in.featured());
        s.setTags(in.tags() != null ? String.join(",", in.tags()) : null);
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
        access.current();
        boolean located = lat != null && lng != null && Math.abs(lat) <= 90 && Math.abs(lng) <= 180;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Salon s : salons.findByActive(true)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("salonId", s.getSalonId());
            m.put("name", s.getName());
            m.put("address", s.getAddress());
            m.put("phone", s.getPhone());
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
        out.put("updatedByName", sch != null ? sch.getUpdatedByName() : null);
        out.put("updatedAt", sch != null ? sch.getUpdatedAt() : null);
        return out;
    }

    public int studentDailyLimit(Long salonId) {
        if (salonId == null) return SalonSchedule.DEFAULT_STUDENT_DAILY_LIMIT;
        return schedules.findById(salonId).map(SalonSchedule::getStudentDailyLimit)
                .orElse(SalonSchedule.DEFAULT_STUDENT_DAILY_LIMIT);
    }

    public record ScheduleInput(List<Map<String, Object>> hours, Integer chairs, Integer studentDailyLimit) {}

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
            for (LocalTime t = hours.open(); !t.plusMinutes(s.getDurationMinutes()).isAfter(hours.close()); t = t.plusMinutes(SLOT_MINUTES)) {
                LocalTime start = t;
                LocalTime end = t.plusMinutes(s.getDurationMinutes());
                boolean past = LocalDateTime.of(date, start).isBefore(now);
                boolean clash = taken.stream().filter(b -> b.getStatus() != Booking.Status.CANCELLED)
                        .anyMatch(b -> overlaps(start, end, b.getStartTime(), b.getStartTime().plusMinutes(b.getDurationMinutes())));
                int used = chairsInUse(salonDay, start, end);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("time", start.toString());
                m.put("available", !past && !clash && used < chairs);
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
        if (start.getMinute() % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("Pick one of the available times");
        }

        Long salonId = s.getSalonId() != null ? s.getSalonId() : (in.salonId() != null ? in.salonId() : p.getSalonId());
        SalonSchedule.Hours hours = hoursFor(salonId, in.date());
        if (hours == null) throw new IllegalArgumentException("The salon is closed that day");
        if (start.isBefore(hours.open()) || end.isAfter(hours.close())) {
            throw new IllegalArgumentException("The salon is open " + hours.open() + " to " + hours.close() + " that day");
        }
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
