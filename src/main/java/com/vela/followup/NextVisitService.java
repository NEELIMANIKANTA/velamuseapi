package com.vela.followup;

import com.vela.catalog.Booking;
import com.vela.catalog.BookingRepository;
import com.vela.catalog.CatalogService;
import com.vela.catalog.ServiceOffering;
import com.vela.catalog.ServiceOfferingRepository;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * When a client's next visit is due, worked out from their consultation's upkeep plan ("every 6-8 weeks"), with the
 * service and stylist to book it with. Used by "Book the next visit" (staff), "Book your refresh" (client) and the
 * follow-up messages, so all of them agree.
 */
@Service
@RequiredArgsConstructor
public class NextVisitService {

    private static final Pattern UPKEEP = Pattern.compile("(\\d+)\\s*(?:(?:-|–|to)\\s*\\d+\\s*)?(weeks?|wks?|months?)", Pattern.CASE_INSENSITIVE);

    private final ConsultationRecordRepository consultations;
    private final ServiceOfferingRepository services;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final CatalogService catalog;
    private final AccessRules access;
    private final JsonMapper json;

    /** Weeks until the next visit: the first number of the upkeep plan (the lower one of "6-8 weeks"); months count as 4 weeks. */
    static Integer weeksIn(String text) {
        if (text == null) return null;
        Matcher m = UPKEEP.matcher(text);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group(1));
        int weeks = m.group(2).toLowerCase(Locale.ROOT).startsWith("m") ? n * 4 : n;
        return weeks > 0 && weeks <= 104 ? weeks : null;
    }

    @SuppressWarnings("unchecked")
    static Integer weeksOf(Map<String, Object> payload) {
        Integer w = weeksIn(str(payload.get("maintenanceCycle")));
        if (w != null) return w;
        Object summary = payload.get("summary");
        return summary instanceof Map<?, ?> s ? weeksIn(str(((Map<String, Object>) s).get("maintenance"))) : null;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> payload(ConsultationRecord r) {
        try {
            return r.getPayload() == null ? Map.of() : json.readValue(r.getPayload(), Map.class);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    static boolean practice(Map<String, Object> payload) {
        return Boolean.TRUE.equals(payload.get("practice"));
    }

    /** The day of the visit in the salon's time zone (signing time, else when it was created). */
    LocalDate visitDay(ConsultationRecord r) {
        LocalDateTime at = r.getSignedAt() != null ? r.getSignedAt() : r.getCreatedAt();
        if (at == null) return LocalDate.now(catalog.zoneOf(r.getSalonId()));
        return at.atZone(ZoneId.systemDefault()).withZoneSameInstant(catalog.zoneOf(r.getSalonId())).toLocalDate();
    }

    /** The catalog service to book again: the one saved with the consultation, else one with the same name. */
    ServiceOffering serviceFor(Map<String, Object> payload, Long salonId) {
        Object id = payload.get("serviceId");
        if (id instanceof Number n) {
            ServiceOffering s = services.findById(n.longValue()).orElse(null);
            if (s != null && Boolean.TRUE.equals(s.getActive()) && (s.getSalonId() == null || Objects.equals(s.getSalonId(), salonId))) return s;
        }
        String name = str(payload.get("service"));
        if (name == null || name.isBlank()) return null;
        List<ServiceOffering> menu = salonId != null ? services.findBySalonIdOrSalonIdIsNullOrderByCategoryAscNameAsc(salonId)
                : services.findAllByOrderByCategoryAscNameAsc();
        return menu.stream().filter(s -> Boolean.TRUE.equals(s.getActive()) && name.trim().equalsIgnoreCase(s.getName())).findFirst().orElse(null);
    }

    Map<String, Object> describe(ConsultationRecord r) {
        Map<String, Object> p = payload(r);
        ServiceOffering s = serviceFor(p, r.getSalonId());
        Long stylistId = s != null && s.getStylistId() != null ? s.getStylistId() : r.getStylistId();
        User stylist = stylistId == null ? null : users.findById(stylistId).orElse(null);
        if (stylist != null && !stylist.hasRole(Role.ROLE_STYLIST) && !stylist.hasRole(Role.ROLE_MANAGER)) stylist = null;
        Integer weeks = weeksOf(p);
        String email = r.getClientEmail();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("consultationId", r.getId());
        out.put("clientEmail", email);
        out.put("clientName", str(p.get("clientName")));
        out.put("clientPhone", str(p.get("clientPhone")));
        out.put("clientHasAccount", email != null && !email.isBlank() && users.findByEmail(email.trim().toLowerCase(Locale.ROOT)).isPresent());
        out.put("serviceId", s != null ? s.getId() : null);
        out.put("serviceName", s != null ? s.getName() : str(p.get("service")));
        out.put("stylistId", stylist != null ? stylist.getUserId() : null);
        out.put("stylistName", stylist != null ? stylist.getFullName() : str(p.get("stylistName")));
        out.put("salonId", r.getSalonId());
        out.put("weeks", weeks);
        out.put("suggestedDate", weeks != null ? visitDay(r).plusWeeks(weeks).toString() : null);
        Booking b = bookings.findByConsultationIdAndStatusOrderByBookingDateAsc(r.getId(), Booking.Status.CONFIRMED).stream().findFirst().orElse(null);
        out.put("booking", b == null ? null : Map.of(
                "id", b.getId(), "date", b.getBookingDate().toString(), "startTime", b.getStartTime().toString(),
                "serviceName", nz(b.getServiceName()), "stylistName", nz(b.getStylistName()),
                "when", CatalogService.whenText(b)));
        return out;
    }

    /** Staff: the next visit for a consultation they can see. */
    @Transactional(readOnly = true)
    public Map<String, Object> forConsultation(String id) {
        UserPrincipal p = access.current();
        boolean staff = AccessRules.has(p, Role.ROLE_MANAGER) || AccessRules.has(p, Role.ROLE_STYLIST) || AccessRules.has(p, Role.ROLE_STUDENT);
        if (!AccessRules.isAdmin(p) && !staff) throw new AccessDeniedException("Only salon staff can book from a consultation");
        ConsultationRecord r = consultations.findById(id).orElseThrow(() -> new IllegalArgumentException("Consultation not found"));
        if (!AccessRules.isAdmin(p) && !Objects.equals(r.getSalonId(), p.getSalonId())) {
            throw new AccessDeniedException("That consultation belongs to another salon");
        }
        return describe(r);
    }

    /** The signed-in client's latest signed (non-practice) consultation, or null. */
    ConsultationRecord latestSigned(String email) {
        return consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(email).stream()
                .filter(r -> r.getSignedAt() != null && !practice(payload(r)))
                .max(Comparator.comparing(ConsultationRecord::getSignedAt)).orElse(null);
    }

    /** Client: when their next visit is due and whether one is already booked. */
    @Transactional(readOnly = true)
    public Map<String, Object> forMe() {
        UserPrincipal p = access.current();
        ConsultationRecord r = latestSigned(p.getUsername());
        if (r == null) return null;
        Map<String, Object> out = describe(r);
        out.put("dueDate", out.get("suggestedDate"));
        out.put("booked", bookings.existsByClientUserIdAndStatusAndBookingDateGreaterThanEqual(
                p.getUserId(), Booking.Status.CONFIRMED, LocalDate.now(catalog.zoneOf(r.getSalonId()))));
        // Only what the client needs (no stored phone/email echo).
        out.remove("clientPhone");
        out.remove("clientHasAccount");
        return out;
    }

    static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
