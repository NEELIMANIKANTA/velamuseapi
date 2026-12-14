package com.vela.importer;

import com.vela.catalog.*;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Brings a business's clients and appointments over from another system, from a spreadsheet saved as CSV.
 * Every import is checked first (nothing saved) and then saved on a second call, so staff see what will happen.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImportService {

    static final int MAX_ROWS = 2000;
    static final long MAX_BYTES = 2L * 1024 * 1024;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("M/d/yyyy"), DateTimeFormatter.ofPattern("M/d/yy"), DateTimeFormatter.ofPattern("M-d-yyyy"),
            DateTimeFormatter.ofPattern("yyyy/M/d"));
    private static final List<DateTimeFormatter> TIMES = List.of(DateTimeFormatter.ofPattern("H:mm"),
            DateTimeFormatter.ofPattern("H:mm:ss"), DateTimeFormatter.ofPattern("h:mm a", Locale.US),
            DateTimeFormatter.ofPattern("h:mma", Locale.US), DateTimeFormatter.ofPattern("h a", Locale.US),
            DateTimeFormatter.ofPattern("ha", Locale.US));

    private final UserRepository users;
    private final SalonRepository salons;
    private final ServiceOfferingRepository services;
    private final BookingRepository bookings;
    private final AccessRules access;

    /** The business being imported into: admins pick one, managers and directors use their own. */
    private Salon target(Long salonId) {
        UserPrincipal p = access.current();
        if (!AccessRules.can(p, Permission.TEAM_MANAGE)) throw new AccessDeniedException("Your role doesn't allow importing clients");
        Long id = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (id == null) throw new IllegalArgumentException("Choose a business to import into");
        if (!AccessRules.isAdmin(p) && !Objects.equals(id, p.getSalonId())) throw new AccessDeniedException("You can only import into your own business");
        return salons.findById(id).orElseThrow(() -> new IllegalArgumentException("Business not found"));
    }

    private record Sheet(Map<String, Integer> cols, List<List<String>> rows) {
        String get(List<String> row, String... names) {
            for (String n : names) {
                Integer i = cols.get(n);
                if (i != null && i < row.size() && !row.get(i).isBlank()) return row.get(i).trim();
            }
            return null;
        }

        boolean has(String... names) {
            return Arrays.stream(names).anyMatch(cols::containsKey);
        }
    }

    private static Sheet read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a CSV file");
        if (file.getSize() > MAX_BYTES) throw new IllegalArgumentException("The file is larger than 2 MB. Split it into smaller files.");
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("").toLowerCase(Locale.ROOT);
        if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
            throw new IllegalArgumentException("Save the spreadsheet as CSV first (File > Save as > CSV), then choose that file.");
        }
        List<List<String>> all = Csv.parse(new String(file.getBytes(), StandardCharsets.UTF_8));
        if (all.size() < 2) throw new IllegalArgumentException("The file needs a heading row and at least one row of data");
        if (all.size() - 1 > MAX_ROWS) throw new IllegalArgumentException("Import at most " + MAX_ROWS + " rows at a time");
        Map<String, Integer> cols = new LinkedHashMap<>();
        List<String> head = all.get(0);
        for (int i = 0; i < head.size(); i++) cols.putIfAbsent(Csv.key(head.get(i)), i);
        return new Sheet(cols, all.subList(1, all.size()));
    }

    private static String nameOf(Sheet s, List<String> row) {
        String full = s.get(row, "name", "fullname", "clientname", "client", "customername", "customer");
        if (full != null) return full;
        String first = s.get(row, "firstname", "first", "clientfirstname");
        String last = s.get(row, "lastname", "last", "surname", "clientlastname");
        String joined = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        return joined.isEmpty() ? null : joined;
    }

    private static String phoneOf(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 11 && digits.startsWith("1")) digits = digits.substring(1);
        return digits.length() >= 6 && digits.length() <= 15 ? digits : null;
    }

    /** An existing person with this email or phone. */
    private User match(String email, String phone) {
        if (email != null) {
            Optional<User> u = users.findByEmail(email.toLowerCase(Locale.ROOT));
            if (u.isPresent()) return u.get();
        }
        if (phone != null) {
            List<User> found = users.findByPhoneIn(List.of(phone, "1" + phone, "+1" + phone));
            if (!found.isEmpty()) return found.get(0);
        }
        return null;
    }

    private User newClient(String name, String email, String phone, Salon salon) {
        return users.save(User.builder().fullName(name.length() > 120 ? name.substring(0, 120) : name)
                .email(email.toLowerCase(Locale.ROOT)).countryCode("+1").phone(phone)
                .roles(new HashSet<>(Set.of(Role.ROLE_CLIENT))).activeRole(Role.ROLE_CLIENT).salon(salon)
                .authProvider("LOCAL").active(true).verified(false).createdAt(LocalDateTime.now()).build());
    }

    private static Map<String, Object> row(int n, String status, String message, Map<String, Object> fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", n);
        m.put("status", status);
        m.put("message", message);
        m.putAll(fields);
        return m;
    }

    private static Map<String, Object> summary(List<Map<String, Object>> rows, boolean saved) {
        Map<String, Long> counts = new TreeMap<>();
        for (Map<String, Object> r : rows) counts.merge(String.valueOf(r.get("status")), 1L, Long::sum);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("saved", saved);
        m.put("counts", counts);
        m.put("rows", rows);
        return m;
    }

    // ------------------------------------------------------------------ clients

    /**
     * Columns: name (or first name + last name), email, phone. NEW: a client account is made (they sign in with
     * "Forgot password" or Google). EXISTS: already in Vela Muse, linked to nothing new. ERROR: not imported.
     */
    @Transactional
    public Map<String, Object> clients(MultipartFile file, boolean commit, Long salonId) throws IOException {
        Salon salon = target(salonId);
        Sheet s = read(file);
        if (!s.has("email", "emailaddress", "clientemail")) throw new IllegalArgumentException("The file needs an Email column");
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int n = 1;
        for (List<String> r : s.rows()) {
            n++;
            String name = nameOf(s, r);
            String email = s.get(r, "email", "emailaddress", "clientemail");
            String rawPhone = s.get(r, "phone", "mobile", "cell", "phonenumber", "mobilephone", "clientphone");
            String phone = phoneOf(rawPhone);
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", name);
            f.put("email", email);
            f.put("phone", rawPhone);
            if (email == null || !EMAIL.matcher(email).matches()) {
                out.add(row(n, "ERROR", email == null ? "No email, so no account can be made" : "The email doesn't look right", f));
                continue;
            }
            if (!seen.add(email.toLowerCase(Locale.ROOT))) {
                out.add(row(n, "ERROR", "This email is in the file twice", f));
                continue;
            }
            if (rawPhone != null && phone == null) {
                out.add(row(n, "ERROR", "The phone number needs 6 to 15 digits", f));
                continue;
            }
            User existing = users.findByEmail(email.toLowerCase(Locale.ROOT)).orElse(null);
            if (existing != null) {
                out.add(row(n, "EXISTS", "Already in Vela Muse", f));
                continue;
            }
            if (name == null || name.length() < 2) {
                out.add(row(n, "ERROR", "No name", f));
                continue;
            }
            if (phone != null && !users.findByPhoneIn(List.of(phone)).isEmpty()) {
                // Phone numbers are unique per person here; keep the client but leave the phone off.
                f.put("note", "Phone already used by someone else; imported without it");
                phone = null;
            }
            if (commit) newClient(name, email, phone, salon);
            out.add(row(n, "NEW", commit ? "Added" : "Will be added", f));
        }
        if (commit) log.info("Imported clients into salon {}: {}", salon.getSalonId(), summary(out, true).get("counts"));
        return summary(out, commit);
    }

    // ------------------------------------------------------------------ appointments

    private static LocalDate date(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.length() > 10 && t.charAt(10) == 'T') t = t.substring(0, 10);
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(t, f);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private static LocalTime time(String raw) {
        if (raw == null) return null;
        String t = raw.trim().toUpperCase(Locale.ROOT).replace(".", "");
        for (DateTimeFormatter f : TIMES) {
            try {
                return LocalTime.parse(t, f);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private static Double money(String raw) {
        if (raw == null) return null;
        try {
            double d = Double.parseDouble(raw.replaceAll("[^0-9.]", ""));
            return d >= 0 && d < 100_000 ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Columns: date, time, service (as named on the menu), and optionally duration (minutes), price, stylist (email or
     * name), client name, client email, client phone, notes and status (completed, cancelled, no-show).
     * Past visits are saved as history; future ones as booked visits. Reminders for future visits are sent only when asked.
     */
    @Transactional
    public Map<String, Object> appointments(MultipartFile file, boolean commit, boolean reminders, Long salonId) throws IOException {
        Salon salon = target(salonId);
        UserPrincipal me = access.current();
        Sheet s = read(file);
        if (!s.has("date", "appointmentdate", "day", "start", "startdate")) throw new IllegalArgumentException("The file needs a Date column");
        if (!s.has("service", "servicename", "services", "appointmenttype")) throw new IllegalArgumentException("The file needs a Service column");
        ZoneId zone = ZoneId.of(com.vela.config.UsTimeZones.orDefault(salon.getTimeZone()));
        LocalDateTime now = LocalDateTime.now(zone);
        Map<String, ServiceOffering> menu = new HashMap<>();
        for (ServiceOffering o : services.findBySalonIdOrSalonIdIsNullOrderByCategoryAscNameAsc(salon.getSalonId())) {
            menu.putIfAbsent(o.getName().toLowerCase(Locale.ROOT).trim(), o);
        }
        Map<String, User> staff = new HashMap<>();
        for (Role r : List.of(Role.ROLE_STYLIST, Role.ROLE_MANAGER)) {
            for (User u : users.findBySalonIdAndRole(salon.getSalonId(), r)) {
                staff.putIfAbsent(u.getEmail().toLowerCase(Locale.ROOT), u);
                if (u.getFullName() != null) staff.putIfAbsent(u.getFullName().toLowerCase(Locale.ROOT).trim(), u);
            }
        }
        Map<String, User> madeNow = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        int n = 1;
        for (List<String> r : s.rows()) {
            n++;
            String rawDate = s.get(r, "date", "appointmentdate", "day", "start", "startdate");
            String rawTime = s.get(r, "time", "starttime", "appointmenttime");
            if (rawTime == null && rawDate != null && rawDate.contains(" ")) {
                rawTime = rawDate.substring(rawDate.indexOf(' ') + 1);
                rawDate = rawDate.substring(0, rawDate.indexOf(' '));
            }
            String serviceName = s.get(r, "service", "servicename", "services", "appointmenttype");
            String stylistRaw = s.get(r, "stylist", "staff", "provider", "employee", "stylistemail", "staffemail");
            String clientName = nameOf(s, r);
            String clientEmail = s.get(r, "clientemail", "email", "emailaddress", "customeremail");
            String clientPhoneRaw = s.get(r, "clientphone", "phone", "mobile", "cell", "customerphone");
            String statusRaw = Optional.ofNullable(s.get(r, "status", "appointmentstatus")).orElse("").toLowerCase(Locale.ROOT);
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("date", rawDate);
            f.put("time", rawTime);
            f.put("service", serviceName);
            f.put("client", clientName != null ? clientName : clientEmail);
            f.put("stylist", stylistRaw);
            LocalDate d = date(rawDate);
            LocalTime t = time(rawTime);
            if (d == null) { out.add(row(n, "ERROR", "The date isn't readable (use 2026-12-31 or 12/31/2026)", f)); continue; }
            if (t == null) { out.add(row(n, "ERROR", "The time isn't readable (use 14:30 or 2:30 PM)", f)); continue; }
            if (d.isBefore(now.toLocalDate().minusYears(5)) || d.isAfter(now.toLocalDate().plusYears(1))) {
                out.add(row(n, "ERROR", "Dates must be within the last 5 years or the next year", f));
                continue;
            }
            ServiceOffering svc = serviceName == null ? null : menu.get(serviceName.toLowerCase(Locale.ROOT).trim());
            if (svc == null) {
                out.add(row(n, "ERROR", "\"" + serviceName + "\" isn't on your service menu. Add it, or rename it in the file.", f));
                continue;
            }
            User stylist = null;
            if (stylistRaw != null) {
                stylist = staff.get(stylistRaw.toLowerCase(Locale.ROOT).trim());
                if (stylist == null) {
                    out.add(row(n, "ERROR", "No stylist here called \"" + stylistRaw + "\" (use their name or email in Vela Muse)", f));
                    continue;
                }
            }
            String phone = phoneOf(clientPhoneRaw);
            String emailKey = clientEmail != null && EMAIL.matcher(clientEmail).matches() ? clientEmail.toLowerCase(Locale.ROOT) : null;
            if (clientEmail != null && emailKey == null) { out.add(row(n, "ERROR", "The client email doesn't look right", f)); continue; }
            User client = emailKey != null && madeNow.containsKey(emailKey) ? madeNow.get(emailKey) : match(emailKey, phone);
            if (client == null && clientName == null) { out.add(row(n, "ERROR", "No client name, email or phone", f)); continue; }
            Integer duration = svc.getDurationMinutes();
            String durRaw = s.get(r, "duration", "durationminutes", "minutes", "length");
            if (durRaw != null) {
                try {
                    int v = Integer.parseInt(durRaw.replaceAll("[^0-9]", ""));
                    if (v >= 5 && v <= 720) duration = v;
                } catch (NumberFormatException ignored) {
                }
            }
            Double price = Optional.ofNullable(money(s.get(r, "price", "amount", "total", "cost"))).orElse(svc.getPrice());
            boolean past = LocalDateTime.of(d, t).isBefore(now);
            Booking.Status status = past ? Booking.Status.COMPLETED : Booking.Status.CONFIRMED;
            boolean noShow = statusRaw.contains("no") && statusRaw.contains("show");
            if (statusRaw.contains("cancel") || noShow) status = Booking.Status.CANCELLED;
            Long clientId = client != null ? client.getUserId() : null;
            // The same visit already here: same client (by account, or by name or phone for visits without one),
            // same day and time at this business. Importing a file twice must not double the book.
            boolean already = clientId != null
                    ? bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(clientId).stream()
                        .anyMatch(b -> Objects.equals(b.getSalonId(), salon.getSalonId()) && d.equals(b.getBookingDate()) && t.equals(b.getStartTime()))
                    : bookings.findBySalonIdAndBookingDate(salon.getSalonId(), d).stream()
                        .anyMatch(b -> t.equals(b.getStartTime()) && b.getClientUserId() == null
                                && ((clientName != null && clientName.equalsIgnoreCase(Optional.ofNullable(b.getClientName()).orElse("")))
                                    || (phone != null && phone.equals(phoneOf(b.getClientPhone())))));
            if (already) {
                out.add(row(n, "SKIPPED", "Already in Vela Muse", f));
                continue;
            }
            String label = status == Booking.Status.CANCELLED ? (noShow ? "No-show" : "Cancelled") : past ? "Past visit" : "Booked";
            String clientNote = client == null && emailKey != null ? "new client account" : client == null ? "name and phone only" : "existing client";
            f.put("clientMatch", clientNote);
            if (commit) {
                if (client == null && emailKey != null) {
                    String pPhone = phone != null && users.findByPhoneIn(List.of(phone)).isEmpty() ? phone : null;
                    client = newClient(clientName != null ? clientName : emailKey, emailKey, pPhone, salon);
                    madeNow.put(emailKey, client);
                }
                LocalDateTime stamp = LocalDateTime.now();
                Booking b = Booking.builder()
                        .id("BK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT))
                        .serviceId(svc.getId()).serviceName(svc.getName()).price(price).listPrice(price).durationMinutes(duration)
                        .clientUserId(client != null ? client.getUserId() : null)
                        .clientName(client != null ? client.getFullName() : clientName)
                        .clientPhone(client != null && client.getPhone() != null ? client.getPhone() : phone)
                        .salonId(salon.getSalonId()).salonName(salon.getName())
                        .stylistId(stylist != null ? stylist.getUserId() : null).stylistName(stylist != null ? stylist.getFullName() : null)
                        .bookingDate(d).startTime(t).status(status)
                        .notes(Optional.ofNullable(s.get(r, "notes", "note", "comments")).map(x -> x.length() > 500 ? x.substring(0, 500) : x)
                                .map(x -> "Imported. " + x).orElse("Imported"))
                        .noShow(noShow ? Boolean.TRUE : null)
                        .createdByUserId(me.getUserId())
                        .build();
                if (past || !reminders) {
                    b.setReminderDaySentAt(stamp);
                    b.setReminderSoonSentAt(stamp);
                }
                if (past) b.setRebookNudgeSentAt(stamp);
                if (status == Booking.Status.CANCELLED) b.setCancelledAt(stamp);
                bookings.save(b);
            } else if (client == null && emailKey != null) {
                madeNow.put(emailKey, null);
            }
            out.add(row(n, "NEW", label + (commit ? ", added" : ", will be added"), f));
        }
        if (commit) log.info("Imported appointments into salon {}: {}", salon.getSalonId(), summary(out, true).get("counts"));
        return summary(out, commit);
    }
}
