package com.vela.school;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.vela.billing.BillingService;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.mail.EmailService;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.roles.PermissionResolver;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A school's student registration link: share it or print its QR code, and new students sign up themselves.
 * They prove the email is theirs with a code sent to it, choose a password, and (with approval on, the default) wait
 * until the school approves them; only then is the account made. The same duplicate checks as adding by hand apply.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JoinService {

    static final int CODE_MINUTES = 15;
    static final int CODE_TRIES = 5;
    static final int CODES_PER_EMAIL_PER_HOUR = 4;
    static final int CODES_PER_IP_PER_HOUR = 20;

    private final JoinLinkRepository links;
    private final JoinRequestRepository requests;
    private final StudentIntakeService intake;
    private final SchoolSettingsRepository settingsRepo;
    private final UserRepository users;
    private final PermissionResolver permissions;
    private final AccessRules access;
    private final EmailService email;
    private final Notifier notifier;
    private final BillingService billing;
    private final PasswordEncoder encoder;

    private final SecureRandom random = new SecureRandom();
    /** Sign-up codes by link and email; kept only in memory (they last minutes). */
    private final Map<String, Code> codes = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> recent = new ConcurrentHashMap<>();

    private record Code(String hash, long expiresAt, int[] tries) {}

    // ------------------------------------------------------------------ the school's side

    private UserPrincipal manager() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.STUDENTS_MANAGE) || AccessRules.can(p, Permission.TEAM_MANAGE)) return p;
        throw new AccessDeniedException("Your role doesn't allow managing student sign-ups");
    }

    private String url(JoinLink l) {
        return billing.webAddress() + "/join/" + l.getToken();
    }

    private Optional<JoinLink> current(Long salon) {
        return links.findBySalonIdAndReplacedFalse(salon).stream().max(Comparator.comparing(JoinLink::getId));
    }

    private Map<String, Object> linkJson(Long salon, UserPrincipal p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("schoolName", intake.school(salon).getName());
        JoinLink l = current(salon).orElse(null);
        if (l == null) {
            m.put("link", null);
        } else {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("url", url(l));
            j.put("token", l.getToken());
            j.put("qrPath", "/public/join/" + l.getToken() + "/qr.png");
            j.put("active", l.isActive());
            j.put("requireApproval", l.isRequireApproval());
            j.put("signUps", l.getSignUps());
            j.put("createdAt", l.getCreatedAt());
            j.put("createdByName", l.getCreatedByName());
            m.put("link", j);
        }
        m.put("pending", requests.countBySalonIdAndStatus(salon, JoinRequest.Status.PENDING));
        m.put("emailReady", email.readyFor(salon));
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> link(Long salonId) {
        UserPrincipal p = manager();
        return linkJson(StudentIntakeService.schoolOf(p, salonId), p);
    }

    /** A new link; the old one stops working at once. Approval stays as it was (on for a first link). */
    @Transactional
    public Map<String, Object> newLink(Long salonId) {
        UserPrincipal p = manager();
        Long salon = StudentIntakeService.schoolOf(p, salonId);
        boolean approval = true;
        for (JoinLink old : links.findBySalonIdAndReplacedFalse(salon)) {
            approval = old.isRequireApproval();
            old.setReplaced(true);
            old.setActive(false);
            links.save(old);
        }
        byte[] raw = new byte[18];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        links.save(JoinLink.builder().salonId(salon).token(token).active(true).replaced(false).requireApproval(approval)
                .signUps(0).createdByName(p.getFullName()).createdAt(Instant.now()).build());
        log.info("New student registration link for school {} by {}", salon, p.getFullName());
        return linkJson(salon, p);
    }

    public record LinkSettings(Boolean active, Boolean requireApproval) {}

    @Transactional
    public Map<String, Object> updateLink(Long salonId, LinkSettings in) {
        UserPrincipal p = manager();
        Long salon = StudentIntakeService.schoolOf(p, salonId);
        JoinLink l = current(salon).orElseThrow(() -> new IllegalArgumentException("Make a registration link first"));
        if (in.active() != null) l.setActive(in.active());
        if (in.requireApproval() != null) l.setRequireApproval(in.requireApproval());
        links.save(l);
        return linkJson(salon, p);
    }

    private static Map<String, Object> requestJson(JoinRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("fullName", r.getFullName());
        m.put("email", r.getEmail());
        m.put("phone", r.getPhone() == null ? null : Objects.toString(r.getCountryCode(), "+1") + " " + r.getPhone());
        m.put("programme", r.getProgramme());
        m.put("status", r.getStatus().name());
        m.put("createdAt", r.getCreatedAt());
        m.put("decidedAt", r.getDecidedAt());
        m.put("decidedByName", r.getDecidedByName());
        m.put("reason", r.getReason());
        m.put("userId", r.getUserId());
        return m;
    }

    /** Waiting sign-ups, plus the last 50 decided ones. */
    @Transactional(readOnly = true)
    public Map<String, Object> requests(Long salonId) {
        UserPrincipal p = manager();
        Long salon = StudentIntakeService.schoolOf(p, salonId);
        List<Map<String, Object>> pending = new ArrayList<>();
        for (JoinRequest r : requests.findBySalonIdAndStatusOrderByCreatedAtDesc(salon, JoinRequest.Status.PENDING)) {
            Map<String, Object> j = requestJson(r);
            StudentIntakeService.Check c = intake.check(salon, r.getEmail(), r.getPhone(), Objects.toString(r.getCountryCode(), "+1"), r.getFullName());
            // Since they signed up, the email may have been added another way.
            j.put("check", c.result().equals("PENDING") ? "NEW" : c.result());
            j.put("checkMessage", c.result().equals("PENDING") ? null : c.message());
            j.put("sameName", c.sameName());
            pending.add(j);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pending", pending);
        m.put("decided", requests.findTop50BySalonIdAndStatusNotOrderByDecidedAtDesc(salon, JoinRequest.Status.PENDING).stream()
                .map(JoinService::requestJson).toList());
        return m;
    }

    private JoinRequest pendingFor(UserPrincipal p, Long id) {
        JoinRequest r = requests.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Sign-up not found"));
        if (!AccessRules.isAdmin(p) && !Objects.equals(r.getSalonId(), p.getSalonId())) throw new AccessDeniedException("This sign-up is for another school");
        if (r.getStatus() != JoinRequest.Status.PENDING) throw new IllegalArgumentException("This sign-up was already " + r.getStatus().name().toLowerCase(Locale.ROOT));
        return r;
    }

    public record ApproveInput(String programme, LocalDate startDate, Long mentorUserId) {}

    @Transactional
    public Map<String, Object> approve(Long id, ApproveInput in) {
        UserPrincipal p = manager();
        JoinRequest r = pendingFor(p, id);
        Salon school = intake.school(r.getSalonId());
        String cc = Objects.toString(r.getCountryCode(), "+1");
        StudentIntakeService.Check c = intake.check(r.getSalonId(), r.getEmail(), r.getPhone(), cc, r.getFullName());
        if (c.result().equals("PENDING")) c = new StudentIntakeService.Check("NEW", "", null, c.sameName());
        if (c.result().equals("PHONE")) {   // keep the sign-up; just leave the phone off
            r.setPhone(null);
            c = intake.check(r.getSalonId(), r.getEmail(), null, cc, r.getFullName());
            if (c.result().equals("PENDING")) c = new StudentIntakeService.Check("NEW", "", null, c.sameName());
        }
        if (!c.ok()) throw new IllegalArgumentException(c.message() + " Decline this sign-up instead.");
        Long mentorId = in == null ? null : intake.mentor(r.getSalonId(), in.mentorUserId(), null);
        String programme = in != null && in.programme() != null && !in.programme().isBlank()
                ? StudentIntakeService.programme(in.programme()) : r.getProgramme();
        User u = intake.create(school, c, r.getFullName(), r.getEmail(), cc, r.getPhone(),
                c.result().equals("CLIENT") ? null : r.getPasswordHash(), programme, in == null ? null : in.startDate(), mentorId,
                new StudentIntakeService.Source(p.getUserId(), p.getFullName(), "Signed up with the registration link; approved by " + p.getFullName()));
        r.setStatus(JoinRequest.Status.APPROVED);
        r.setDecidedAt(Instant.now());
        r.setDecidedByName(p.getFullName());
        r.setUserId(u.getUserId());
        r.setPasswordHash(null);   // no longer needed
        requests.save(r);
        boolean sent = email.send(EmailService.JOIN_APPROVED, r.getEmail(), Map.of("name", StudentIntakeService.firstName(r.getFullName()),
                "email", r.getEmail(), "salonName", school.getName(), "signInLink", billing.webAddress() + "/login"), school.getSalonId());
        Map<String, Object> m = new LinkedHashMap<>(requests(r.getSalonId()));
        m.put("message", r.getFullName() + " is now a student" + (sent ? ". We emailed them to sign in." : "."));
        m.put("userId", u.getUserId());
        return m;
    }

    public record DeclineInput(String reason) {}

    @Transactional
    public Map<String, Object> decline(Long id, DeclineInput in) {
        UserPrincipal p = manager();
        JoinRequest r = pendingFor(p, id);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() > 300) reason = reason.substring(0, 300);
        r.setStatus(JoinRequest.Status.DECLINED);
        r.setDecidedAt(Instant.now());
        r.setDecidedByName(p.getFullName());
        r.setReason(reason.isEmpty() ? null : reason);
        r.setPasswordHash(null);
        requests.save(r);
        Salon school = intake.school(r.getSalonId());
        email.send(EmailService.JOIN_DECLINED, r.getEmail(), Map.of("name", StudentIntakeService.firstName(r.getFullName()),
                "salonName", school.getName(), "reason", reason), school.getSalonId());
        Map<String, Object> m = new LinkedHashMap<>(requests(r.getSalonId()));
        m.put("message", r.getFullName() + "'s sign-up was declined. No account was made.");
        return m;
    }

    // ------------------------------------------------------------------ the public sign-up page

    private JoinLink open(String token) {
        JoinLink l = token == null || token.length() > 40 ? null : links.findByToken(token).orElse(null);
        if (l == null || l.isReplaced()) throw new IllegalArgumentException("This sign-up link isn't working. Ask your school for the current one.");
        return l;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> page(String token) {
        JoinLink l = open(token);
        Salon school = intake.school(l.getSalonId());
        SchoolSettings st = settingsRepo.findById(l.getSalonId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schoolName", school.getName());
        m.put("imageUrl", school.getImageUrl());
        m.put("open", l.isActive());
        m.put("requireApproval", l.isRequireApproval());
        m.put("programmeWord", EnrolmentService.programmeWord(st));
        m.put("emailReady", email.readyFor(l.getSalonId()));
        m.put("codeMinutes", CODE_MINUTES);
        return m;
    }

    public record CodeInput(String email) {}

    /** Emails a 6-digit code. Same answer whether or not the email has an account. */
    public Map<String, Object> sendCode(String token, CodeInput in, String ip) {
        JoinLink l = open(token);
        if (!l.isActive()) throw new IllegalArgumentException("This school isn't taking sign-ups right now.");
        String mail = StudentIntakeService.cleanEmail(in == null ? null : in.email());
        if (mail == null || mail.length() > 200 || !StudentIntakeService.EMAIL.matcher(mail).matches()) {
            throw new IllegalArgumentException("Enter a valid email");
        }
        if (!email.readyFor(l.getSalonId())) {
            throw new IllegalArgumentException("This school can't send sign-up codes by email yet. Ask the school to add you.");
        }
        if (limited("ip:" + ip, CODES_PER_IP_PER_HOUR) || limited("email:" + mail, CODES_PER_EMAIL_PER_HOUR)) {
            throw new IllegalArgumentException("Too many codes asked for. Try again in an hour.");
        }
        String code = String.format("%06d", random.nextInt(1_000_000));
        codes.put(key(l, mail), new Code(sha256(code), System.currentTimeMillis() + CODE_MINUTES * 60_000L, new int[]{0}));
        Salon school = intake.school(l.getSalonId());
        email.send(EmailService.JOIN_CODE, mail, Map.of("code", code, "minutes", String.valueOf(CODE_MINUTES),
                "salonName", school.getName()), school.getSalonId());
        return Map.of("sent", true, "message", "We sent a 6-digit code to " + mail + ". It works for " + CODE_MINUTES + " minutes.");
    }

    public record SignUpInput(String email, String code, String fullName, String countryCode, String phone, String password,
                              String programme) {}

    @Transactional
    public Map<String, Object> signUp(String token, SignUpInput in) {
        JoinLink l = open(token);
        if (!l.isActive()) throw new IllegalArgumentException("This school isn't taking sign-ups right now.");
        String mail = StudentIntakeService.cleanEmail(in.email());
        // 1. The code proves the email is theirs.
        Code c = mail == null ? null : codes.get(key(l, mail));
        if (c == null || c.expiresAt() < System.currentTimeMillis()) {
            throw new IllegalArgumentException("The code has expired. Ask for a new one.");
        }
        String typed = in.code() == null ? "" : in.code().replaceAll("[^0-9]", "");
        if (!MessageDigest.isEqual(c.hash().getBytes(StandardCharsets.UTF_8), sha256(typed).getBytes(StandardCharsets.UTF_8))) {
            if (++c.tries()[0] >= CODE_TRIES) codes.remove(key(l, mail));
            throw new IllegalArgumentException(c.tries()[0] >= CODE_TRIES ? "Too many wrong codes. Ask for a new one." : "That code isn't right");
        }
        // 2. Their details.
        String name = StudentIntakeService.cleanName(in.fullName());
        if (name == null || name.length() < 2) throw new IllegalArgumentException("Enter your full name");
        if (in.password() == null || in.password().length() < 6 || in.password().length() > 100) {
            throw new IllegalArgumentException("Choose a password of at least 6 characters");
        }
        String cc = StudentIntakeService.countryCode(in.countryCode());
        String ph = StudentIntakeService.phone(in.phone(), cc);
        // 3. The same checks as adding by hand, worded for the person signing up.
        Long salon = l.getSalonId();
        StudentIntakeService.Check check = intake.check(salon, mail, ph, cc, name);
        switch (check.result()) {
            case "STUDENT" -> throw new IllegalArgumentException("You're already a student here. Sign in with this email.");
            case "PAST" -> throw new IllegalArgumentException("You were a student here before. Ask the school to restore your place.");
            case "PENDING" -> throw new IllegalArgumentException("You've already signed up. The school will review it soon.");
            case "PHONE" -> throw new IllegalArgumentException("Another account uses this phone number. Leave it empty or use another.");
            case "CLIENT" -> throw new IllegalArgumentException("You already have a Vela Muse account as a client here. Ask the school to add you as a student.");
            case "OTHER" -> throw new IllegalArgumentException("This email already has a Vela Muse account. Ask your school to add you.");
            case "INVALID" -> throw new IllegalArgumentException(check.message());
            default -> { }
        }
        codes.remove(key(l, mail));
        l.setSignUps(l.getSignUps() + 1);
        links.save(l);
        String programme = StudentIntakeService.programme(in.programme());
        String hash = encoder.encode(in.password());
        Salon school = intake.school(salon);
        if (!l.isRequireApproval()) {
            User u = intake.create(school, check, name, mail, cc, ph, hash, programme, null, null,
                    new StudentIntakeService.Source(null, name, "Signed up with the registration link"));
            notifyStaff(salon, "New student: " + name, name + " signed up with your registration link and is now a student.", "students");
            return Map.of("status", "ACTIVE", "userId", u.getUserId(),
                    "message", "You're a student at " + school.getName() + ". Sign in with " + mail + " and your password.");
        }
        JoinRequest r = requests.save(JoinRequest.builder().salonId(salon).linkId(l.getId()).fullName(name).email(mail)
                .countryCode(cc).phone(ph).passwordHash(hash).programme(programme).status(JoinRequest.Status.PENDING)
                .createdAt(Instant.now()).build());
        notifyStaff(salon, "Student sign-up to approve", name + " (" + mail + ") signed up with your registration link.", "students");
        log.info("Student sign-up {} waiting for school {}", r.getId(), salon);
        return Map.of("status", "PENDING",
                "message", "Thanks, " + StudentIntakeService.firstName(name) + ". " + school.getName()
                        + " will review your sign-up. We'll email you when you can sign in.");
    }

    /** Everyone at the school who manages the team (they approve sign-ups). */
    private void notifyStaff(Long salon, String title, String body, String link) {
        Set<Long> sent = new HashSet<>();
        for (Role role : List.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)) {
            for (User u : users.findBySalonIdAndRole(salon, role)) {
                if (!u.isActive() || !sent.add(u.getUserId())) continue;
                Set<Permission> has = permissions.effectiveAt(u, salon);
                if (has.contains(Permission.STUDENTS_MANAGE) || has.contains(Permission.TEAM_MANAGE)) notifier.inbox(u.getUserId(), "SCHOOL", title, body, link);
            }
        }
    }

    /** The link as a QR code (PNG), for screens and printing. */
    public byte[] qr(String token, int size) {
        JoinLink l = open(token);
        int px = Math.max(160, Math.min(size, 1200));
        try {
            BitMatrix bits = new QRCodeWriter().encode(url(l), BarcodeFormat.QR_CODE, px, px,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
            BufferedImage img = new BufferedImage(bits.getWidth(), bits.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < bits.getHeight(); y++) {
                for (int x = 0; x < bits.getWidth(); x++) img.setRGB(x, y, bits.get(x, y) ? 0x000000 : 0xFFFFFF);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (WriterException | IOException e) {
            throw new IllegalStateException("Couldn't make the QR code", e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String key(JoinLink l, String mail) {
        return l.getId() + ":" + mail;
    }

    private boolean limited(String k, int perHour) {
        long now = System.currentTimeMillis();
        Deque<Long> q = recent.computeIfAbsent(k, x -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < now - 3_600_000L) q.pollFirst();
            if (q.size() >= perHour) return true;
            q.addLast(now);
            return false;
        }
    }

    private static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
