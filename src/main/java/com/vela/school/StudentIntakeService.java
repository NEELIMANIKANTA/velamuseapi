package com.vela.school;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.importer.SheetFile;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.mail.EmailService;
import com.vela.mail.PasswordResetService;
import com.vela.notify.Notifier;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Adding students to a school: one by one, from a CSV or Excel file (checked first, then saved), or (through
 * {@link JoinService}) with the school's registration link. Email is required and unique: one email is one person.
 * Before anyone is added the same checks run everywhere: already a student here, a past student here (restore them
 * instead), a client of this school (they get the student role on their account), an account somewhere else, a phone
 * number someone else uses, and (a warning only) a current student with the same name.
 * <p>
 * New students get a welcome email with a link to choose their password. When email isn't set up the school gets
 * the link to share instead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentIntakeService {

    static final int MAX_ROWS = 1000;
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("M/d/yyyy"), DateTimeFormatter.ofPattern("M/d/yy"), DateTimeFormatter.ofPattern("M-d-yyyy"),
            DateTimeFormatter.ofPattern("yyyy/M/d"), DateTimeFormatter.ofPattern("d.M.yyyy"));

    private final UserRepository users;
    private final SalonRepository salons;
    private final StudentProgressRepository progressRepo;
    private final EnrolmentEventRepository events;
    private final StudentMentorRepository mentors;
    private final JoinRequestRepository requests;
    private final SchoolSettingsRepository settingsRepo;
    private final AccessRules access;
    private final EmailService email;
    private final PasswordResetService passwords;
    private final Notifier notifier;
    private final SchoolMembershipRepository memberships;

    // ------------------------------------------------------------------ who may add, and where

    /** Admin (any school, picked) or anyone with Team management at their own school. */
    UserPrincipal adder() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.STUDENTS_MANAGE) || AccessRules.can(p, Permission.TEAM_MANAGE)) return p;
        throw new AccessDeniedException("Your role doesn't allow adding students");
    }

    static Long schoolOf(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a school first");
        if (!AccessRules.isAdmin(p) && salonId != null && !Objects.equals(salonId, p.getSalonId())) {
            throw new AccessDeniedException("You can only add students to your own school");
        }
        return salon;
    }

    Salon school(Long salonId) {
        return salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("School not found"));
    }

    // ------------------------------------------------------------------ cleaning input

    static String cleanEmail(String raw) {
        return raw == null ? null : raw.trim().toLowerCase(Locale.ROOT);
    }

    static String cleanName(String raw) {
        if (raw == null) return null;
        String n = raw.trim().replaceAll("\\s+", " ");
        return n.length() > 120 ? n.substring(0, 120) : n;
    }

    static String countryCode(String code) {
        if (code == null || code.isBlank()) return "+1";
        String d = code.replaceAll("[^0-9]", "");
        return d.isEmpty() ? "+1" : "+" + d;
    }

    /** Digits only (a US number written with its leading 1 loses it); null when there's none; error when it's not a number. */
    static String phone(String raw, String countryCode) {
        if (raw == null || raw.isBlank()) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if ("+1".equals(countryCode) && digits.length() == 11 && digits.startsWith("1")) digits = digits.substring(1);
        if (digits.length() < 6 || digits.length() > 15) throw new IllegalArgumentException("The phone number needs 6 to 15 digits");
        return digits;
    }

    static String programme(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String p = raw.trim().replaceAll("\\s+", " ");
        return p.length() > 80 ? p.substring(0, 80) : p;
    }

    static LocalDate date(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String t = raw.trim();
        if (t.length() > 10 && t.charAt(10) == 'T') t = t.substring(0, 10);
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(t, f);
            } catch (DateTimeParseException ignored) {
            }
        }
        throw new IllegalArgumentException("The start date doesn't look like a date (use 2026-09-01 or 9/1/2026)");
    }

    // ------------------------------------------------------------------ duplicate checks

    /**
     * INVITE: an account at another school (or business); the school can invite them, and they join when they accept.
     * INVITED: that invite is already waiting.
     * NEW: can be added. CLIENT: a client of this school; they keep their account and get the student role.
     * Everything else stops the add: STUDENT (already a current student here), PAST (a past student here; restore
     * them from their page), PENDING (signed up with the link and waiting for approval), OTHER (an account at another
     * business or with another role), PHONE (someone else uses the phone number), INVALID.
     */
    public record Check(String result, String message, Long userId, List<Map<String, Object>> sameName) {
        boolean ok() {
            return result.equals("NEW") || result.equals("CLIENT");
        }
    }

    Check check(Long salon, String emailRaw, String phoneDigits, String countryCode, String name) {
        String mail = cleanEmail(emailRaw);
        if (mail == null || mail.isEmpty()) return new Check("INVALID", "Email is required: it's how the student signs in", null, List.of());
        if (mail.length() > 200 || !EMAIL.matcher(mail).matches()) return new Check("INVALID", "The email doesn't look right", null, List.of());
        List<Map<String, Object>> same = sameName(salon, name, mail);
        User existing = users.findByEmail(mail).orElse(null);
        if (existing != null) {
            Long theirSalon = existing.getSalon() == null ? null : existing.getSalon().getSalonId();
            boolean here = Objects.equals(theirSalon, salon);
            if (existing.hasRole(Role.ROLE_STUDENT) && here) {
                EnrolmentStatus st = EnrolmentService.statusOf(existing, progressRepo.findById(existing.getUserId()).orElse(null));
                return st.past()
                        ? new Check("PAST", existing.getFullName() + " is a past student here. Open their page and choose Restore.", existing.getUserId(), same)
                        : new Check("STUDENT", existing.getFullName() + " is already a student here.", existing.getUserId(), same);
            }
            boolean clientOnly = existing.getRoles() != null && existing.getRoles().size() == 1 && existing.hasRole(Role.ROLE_CLIENT);
            if (clientOnly && (here || theirSalon == null) && existing.isActive() && !"DELETED".equals(existing.getAuthProvider())) {
                return new Check("CLIENT", existing.getFullName() + " is a client here. They keep their account and also become a student.",
                        existing.getUserId(), same);
            }
            boolean gone = "DELETED".equals(existing.getAuthProvider()) || existing.getDeletedAt() != null;
            if (here && !gone) {
                return new Check("OTHER", existing.getFullName() + " is already part of this school with another role. Use a different email, or ask Vela Muse support.",
                        null, same);
            }
            if (!gone && !existing.hasRole(Role.ROLE_ADMIN)) {
                var place = memberships.findByUserIdAndSalonId(existing.getUserId(), salon).orElse(null);
                if (place != null && place.getStatus() == SchoolMembership.Status.ACTIVE) {
                    return place.getRoles().contains(Role.ROLE_STUDENT)
                            ? new Check("STUDENT", existing.getFullName() + " is already a student here (working at another school now).", existing.getUserId(), same)
                            : new Check("OTHER", existing.getFullName() + " is already part of this school with another role.", null, same);
                }
                if (place != null && place.getStatus() == SchoolMembership.Status.INVITED) {
                    return new Check("INVITED", existing.getFullName() + " has an invite to this school already, waiting for them to accept.",
                            existing.getUserId(), same);
                }
                String where = existing.getSalon() == null ? "" : " at " + existing.getSalon().getName();
                // One login across schools: they join when they accept.
                return new Check("INVITE", existing.getFullName() + " already has a Vela Muse account" + where
                        + ". Send them an invite to join this school; they join when they accept.", existing.getUserId(), same);
            }
            return new Check("OTHER", "This email already has a Vela Muse account with another business or role. Use a different email, or ask Vela Muse support.",
                    null, same);
        }
        if (!requests.findByEmailIgnoreCaseAndStatus(mail, JoinRequest.Status.PENDING).isEmpty()) {
            return new Check("PENDING", "This person signed up with a registration link and is waiting for approval. Approve them under Sign-ups.", null, same);
        }
        if (phoneDigits != null && users.existsByPhoneVariations(countryCode + phoneDigits, phoneDigits, phoneDigits)) {
            return new Check("PHONE", "Another account uses this phone number. Leave the phone empty or use another.", null, same);
        }
        return new Check("NEW", "Ready to add", null, same);
    }

    /** Current students of the school with the same name but another email (maybe the same person twice). */
    private List<Map<String, Object>> sameName(Long salon, String name, String mail) {
        if (name == null || name.isBlank()) return List.of();
        String key = name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT)) {
            if (u.getFullName() == null || !u.getFullName().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT).equals(key)) continue;
            if (mail != null && mail.equalsIgnoreCase(u.getEmail())) continue;
            out.add(Map.of("userId", u.getUserId(), "fullName", u.getFullName(), "email", u.getEmail()));
        }
        return out;
    }

    // ------------------------------------------------------------------ making the student

    /** Who added them, and how: kept in the student's history. */
    record Source(Long byUserId, String byName, String how) {}

    /**
     * Makes the account (or adds the student role to a client's account) and their school record (Active), and
     * assigns the instructor. [passwordHash]: from a sign-up; null means they choose one with the welcome link.
     */
    User create(Salon school, Check c, String fullName, String mail, String countryCode, String phoneDigits, String passwordHash,
                String programme, LocalDate startDate, Long mentorId, Source src) {
        User u;
        if (c.result().equals("CLIENT")) {
            u = users.findById(c.userId()).orElseThrow();
            u.getRoles().add(Role.ROLE_STUDENT);
            u.setSalon(school);
            u = users.save(u);
            notifier.inbox(u.getUserId(), "SCHOOL", "You're a student at " + school.getName(),
                    "Switch to your student role in your profile to see lessons, practice and hours.", "profile");
        } else {
            u = users.save(User.builder().fullName(fullName).email(mail).countryCode(countryCode).phone(phoneDigits)
                    .passwordHash(passwordHash).authProvider("LOCAL")
                    .roles(new HashSet<>(Set.of(Role.ROLE_STUDENT))).activeRole(Role.ROLE_STUDENT).salon(school)
                    .verified(passwordHash != null).active(true).build());
        }
        LocalDate today = LocalDate.now();
        StudentProgress sp = progressRepo.findById(u.getUserId())
                .orElseGet(() -> StudentProgress.builder().studentUserId(null).build());
        sp.setStudentUserId(u.getUserId());
        sp.setSalonId(school.getSalonId());
        if (startDate != null) sp.setStartDate(startDate);
        if (programme != null) sp.setProgramme(programme);
        sp.setStatus(EnrolmentStatus.ACTIVE);
        sp.setStatusSince(today);
        sp.setStatusReason(null);
        sp.setStatusByName(src.byName());
        sp.setUpdatedAt(Instant.now());
        progressRepo.save(sp);
        events.save(EnrolmentEvent.builder().studentUserId(u.getUserId()).salonId(school.getSalonId()).fromStatus(null)
                .toStatus(EnrolmentStatus.ACTIVE).reason(src.how()).byUserId(src.byUserId()).byName(src.byName()).at(Instant.now()).build());
        if (mentorId != null) {
            mentors.save(StudentMentor.builder().studentUserId(u.getUserId()).mentorUserId(mentorId)
                    .salonId(school.getSalonId()).assignedByName(src.byName()).build());
        }
        log.info("Student {} ({}) added to school {}: {}", u.getUserId(), mail, school.getSalonId(), src.how());
        return u;
    }

    /** An instructor (stylist) of this school, by id, email or name; null when blank. */
    Long mentor(Long salon, Long mentorId, String emailOrName) {
        if (mentorId == null && (emailOrName == null || emailOrName.isBlank())) return null;
        for (User s : users.findBySalonIdAndRole(salon, Role.ROLE_STYLIST)) {
            if (!s.isActive()) continue;
            if (mentorId != null && mentorId.equals(s.getUserId())) return s.getUserId();
            if (emailOrName != null && (emailOrName.trim().equalsIgnoreCase(s.getEmail())
                    || emailOrName.trim().replaceAll("\\s+", " ").equalsIgnoreCase(s.getFullName()))) return s.getUserId();
        }
        throw new IllegalArgumentException(mentorId != null ? "That instructor isn't on this school's team"
                : "No instructor called \"" + emailOrName.trim() + "\" at this school");
    }

    /** Sends the welcome email; returns whether it went. */
    boolean sendWelcome(User u, Salon school, String link) {
        return email.send(EmailService.STUDENT_WELCOME, u.getEmail(), Map.of(
                "name", firstName(u.getFullName()), "email", u.getEmail(), "salonName", school.getName(),
                "setPasswordLink", link, "days", String.valueOf(PasswordResetService.WELCOME_DAYS)), school.getSalonId());
    }

    static String firstName(String full) {
        if (full == null || full.isBlank()) return "there";
        return full.trim().split("\\s+")[0];
    }

    // ------------------------------------------------------------------ one by one

    public record StudentInput(Long salonId, String fullName, String email, String countryCode, String phone, String programme,
                               LocalDate startDate, Long mentorUserId, Boolean sendWelcome) {}

    /** The checks only, for the form (as the email is typed) and before saving. */
    @Transactional(readOnly = true)
    public Map<String, Object> checkOne(StudentInput in) {
        UserPrincipal p = adder();
        Long salon = schoolOf(p, in.salonId());
        String cc = countryCode(in.countryCode());
        String ph;
        try {
            ph = phone(in.phone(), cc);
        } catch (IllegalArgumentException e) {
            return checkJson(new Check("INVALID", e.getMessage(), null, List.of()));
        }
        return checkJson(check(salon, in.email(), ph, cc, cleanName(in.fullName())));
    }

    private static Map<String, Object> checkJson(Check c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("result", c.result());
        m.put("ok", c.ok());
        m.put("message", c.message());
        m.put("userId", c.userId());
        m.put("sameName", c.sameName());
        return m;
    }

    @Transactional
    public Map<String, Object> addOne(StudentInput in) {
        UserPrincipal p = adder();
        Long salon = schoolOf(p, in.salonId());
        Salon school = school(salon);
        String name = cleanName(in.fullName());
        if (name == null || name.length() < 2) throw new IllegalArgumentException("Enter the student's full name");
        String cc = countryCode(in.countryCode());
        String ph = phone(in.phone(), cc);
        Check c = check(salon, in.email(), ph, cc, name);
        if (!c.ok()) throw new IllegalArgumentException(c.message());
        if (in.startDate() != null && in.startDate().isAfter(LocalDate.now().plusYears(2))) {
            throw new IllegalArgumentException("The start date is more than two years away");
        }
        Long mentorId = mentor(salon, in.mentorUserId(), null);
        User u = create(school, c, name, cleanEmail(in.email()), cc, ph, null, programme(in.programme()), in.startDate(), mentorId,
                new Source(p.getUserId(), p.getFullName(), "Added by " + p.getFullName()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userId", u.getUserId());
        out.put("fullName", u.getFullName());
        out.put("result", c.result());
        if (c.result().equals("CLIENT")) {
            out.put("emailSent", false);
            out.put("message", u.getFullName() + " is now also a student. They sign in as before and switch to their student role.");
        } else {
            out.putAll(welcome(u, school, !Boolean.FALSE.equals(in.sendWelcome())));
        }
        return out;
    }

    /** A new set-password link: emailed when [send] and email works, otherwise handed back to share. */
    private Map<String, Object> welcome(User u, Salon school, boolean send) {
        String link = passwords.welcomeLink(u);
        boolean sent = send && sendWelcome(u, school, link);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("emailSent", sent);
        if (!sent) m.put("setPasswordLink", link);
        m.put("linkDays", PasswordResetService.WELCOME_DAYS);
        m.put("message", sent ? "Welcome email sent to " + u.getEmail() + ". They choose a password with the link in it."
                : send ? "Email isn't set up, so nothing was sent. Share this link with " + firstName(u.getFullName()) + " to choose a password."
                : "No email sent. Share this link with " + firstName(u.getFullName()) + " to choose a password.");
        return m;
    }

    /**
     * Sends (again) the welcome email, for a student who hasn't chosen a password yet. Someone who already has
     * one gets nothing here: they use "Forgot password".
     */
    @Transactional
    public Map<String, Object> resendWelcome(Long studentId) {
        UserPrincipal p = adder();
        User u = users.findById(studentId == null ? -1L : studentId).orElseThrow(() -> new IllegalArgumentException("Student not found"));
        Long salon = u.getSalon() == null ? null : u.getSalon().getSalonId();
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(u.getFullName() + " is not a student");
        if (!AccessRules.isAdmin(p) && !Objects.equals(salon, p.getSalonId())) throw new AccessDeniedException("This student belongs to another school");
        if (!u.isActive()) throw new IllegalArgumentException("Their account is off. Restore them first.");
        if (u.getPasswordHash() != null && !u.getPasswordHash().isBlank()) {
            throw new IllegalArgumentException(firstName(u.getFullName()) + " has already chosen a password. If they forgot it, they can use Forgot password.");
        }
        if (u.getAuthProvider() != null && !"LOCAL".equalsIgnoreCase(u.getAuthProvider())) {
            throw new IllegalArgumentException(firstName(u.getFullName()) + " signs in with " + u.getAuthProvider().charAt(0)
                    + u.getAuthProvider().substring(1).toLowerCase(Locale.ROOT) + ", so there's no password to choose.");
        }
        return welcome(u, school(salon), true);
    }

    // ------------------------------------------------------------------ from a file

    static final String[] NAME = {"name", "fullname", "studentname", "student"};
    static final String[] FIRST = {"firstname", "first", "givenname"};
    static final String[] LAST = {"lastname", "last", "surname", "familyname"};
    static final String[] MAIL = {"email", "emailaddress", "studentemail", "mail"};
    static final String[] PHONE = {"phone", "mobile", "cell", "phonenumber", "mobilephone", "mobilenumber"};
    static final String[] CC = {"countrycode", "phonecountrycode"};
    static final String[] PROGRAMME = {"programme", "program", "course", "internship", "apprenticeship", "training"};
    static final String[] START = {"startdate", "start", "started", "enrolled", "enrolmentdate", "enrollmentdate", "joined"};
    static final String[] MENTOR = {"instructor", "mentor", "instructoremail", "mentoremail", "educator"};

    /** A sample file to fill in (CSV opens in Excel). */
    public String template() {
        return "First name,Last name,Email,Phone,Programme,Start date,Instructor\r\n"
                + "Maya,Lopez,maya.lopez@example.com,5551234567,Cosmetology,2026-09-01,instructor@yourschool.com\r\n";
    }

    /**
     * Checks every row and, with [commit], adds the ones that can be added. Rows: NEW (will be / was added), CLIENT
     * (a client here who becomes a student too), and the ones skipped: STUDENT, PAST, PENDING, OTHER, PHONE, ERROR.
     */
    @Transactional
    public Map<String, Object> importFile(MultipartFile file, boolean commit, boolean sendWelcome, Long salonId) throws IOException {
        UserPrincipal p = adder();
        Long salon = schoolOf(p, salonId);
        Salon school = school(salon);
        SheetFile s = SheetFile.read(file, MAX_ROWS);
        if (!s.has(MAIL)) throw new IllegalArgumentException("The file needs an Email column: email is how each student signs in");
        if (!s.has(NAME) && !s.has(FIRST)) throw new IllegalArgumentException("The file needs a Name column (or First name and Last name)");
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> seenEmail = new HashSet<>();
        Set<String> seenPhone = new HashSet<>();
        int added = 0, emailed = 0, n = 1;
        for (List<String> r : s.rows()) {
            n++;
            String name = s.get(r, NAME);
            if (name == null) {
                String first = s.get(r, FIRST), last = s.get(r, LAST);
                name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
            }
            name = cleanName(name);
            String mail = cleanEmail(s.get(r, MAIL));
            String rawPhone = s.get(r, PHONE);
            String cc = countryCode(s.get(r, CC));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("row", n);
            row.put("name", name);
            row.put("email", mail);
            row.put("phone", rawPhone);
            row.put("programme", programme(s.get(r, PROGRAMME)));
            row.put("startDate", s.get(r, START));
            row.put("instructor", s.get(r, MENTOR));
            rows.add(row);
            String ph;
            LocalDate start;
            Long mentorId = null;
            try {
                if (name == null || name.length() < 2) throw new IllegalArgumentException("No name");
                ph = phone(rawPhone, cc);
                start = date(s.get(r, START));
                if (start != null && start.isAfter(LocalDate.now().plusYears(2))) throw new IllegalArgumentException("The start date is more than two years away");
                if (start != null) row.put("startDate", start.toString()); // shown as read, so "3/4" isn't ambiguous
            } catch (IllegalArgumentException e) {
                status(row, "ERROR", e.getMessage());
                continue;
            }
            if (mail != null && !seenEmail.add(mail)) {
                status(row, "ERROR", "This email is in the file twice");
                continue;
            }
            if (ph != null && !seenPhone.add(ph)) {
                status(row, "ERROR", "This phone number is in the file twice");
                continue;
            }
            Check c = check(salon, mail, ph, cc, name);
            if (!c.sameName().isEmpty()) row.put("warning", "Same name as a current student (" + c.sameName().get(0).get("email") + "). Check it isn't the same person.");
            if (!c.ok()) {
                status(row, c.result().equals("INVALID") ? "ERROR" : c.result(), c.message());
                if (c.userId() != null) row.put("userId", c.userId());
                continue;
            }
            String instructor = s.get(r, MENTOR);
            try {
                mentorId = mentor(salon, null, instructor);
            } catch (IllegalArgumentException e) {
                row.put("warning", e.getMessage() + ". Added without an instructor.");
            }
            status(row, c.result(), c.result().equals("CLIENT")
                    ? (commit ? "Was a client here; now also a student" : "A client here; will also become a student")
                    : (commit ? "Added" : "Will be added"));
            if (commit) {
                User u = create(school, c, name, mail, cc, ph, null, programme(s.get(r, PROGRAMME)), start, mentorId,
                        new Source(p.getUserId(), p.getFullName(), "Added from a file by " + p.getFullName()));
                row.put("userId", u.getUserId());
                added++;
                if (c.result().equals("NEW") && sendWelcome) {
                    String link = passwords.welcomeLink(u);
                    if (sendWelcome(u, school, link)) emailed++;
                }
            }
        }
        Map<String, Long> counts = new TreeMap<>();
        for (Map<String, Object> r : rows) counts.merge(String.valueOf(r.get("status")), 1L, Long::sum);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", commit);
        out.put("counts", counts);
        out.put("toAdd", counts.getOrDefault("NEW", 0L) + counts.getOrDefault("CLIENT", 0L));
        out.put("added", added);
        out.put("emailed", emailed);
        out.put("emailReady", email.readyFor(salon));
        out.put("rows", rows);
        if (commit) log.info("Imported {} students into school {} ({} welcome emails)", added, salon, emailed);
        return out;
    }

    private static void status(Map<String, Object> row, String status, String message) {
        row.put("status", status);
        row.put("message", message);
    }

    /** What the add form needs: the school's instructors and its word for the course. */
    @Transactional(readOnly = true)
    public Map<String, Object> formData(Long salonId) {
        UserPrincipal p = adder();
        Long salon = schoolOf(p, salonId);
        List<Map<String, Object>> list = new ArrayList<>();
        for (User s : users.findBySalonIdAndRole(salon, Role.ROLE_STYLIST)) {
            if (s.isActive()) list.add(Map.of("userId", s.getUserId(), "fullName", s.getFullName()));
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("fullName"))));
        SchoolSettings st = settingsRepo.findById(salon).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("schoolName", school(salon).getName());
        m.put("instructors", list);
        m.put("programmeWord", EnrolmentService.programmeWord(st));
        m.put("emailReady", email.readyFor(salon));
        return m;
    }
}
