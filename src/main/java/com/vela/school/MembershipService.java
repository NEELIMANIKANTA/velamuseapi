package com.vela.school;

import com.vela.billing.BillingService;
import com.vela.entity.*;
import com.vela.mail.EmailService;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserResponse;
import com.vela.notify.Notifier;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.*;
import com.vela.security.AccessRules;
import com.vela.security.JwtTokenProvider;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * One login across several schools. The account holds the school the person is working in now; a membership row
 * holds their roles (and a student's progress) for every school, and switching swaps the two. Joining another school
 * is by invite, which the person must accept, or by the Admin linking them directly.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MembershipService {

    /** Roles that belong to the person, not to a school. */
    static final Set<Role> PERSONAL = EnumSet.of(Role.ROLE_CLIENT, Role.ROLE_ADMIN);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SchoolMembershipRepository memberships;
    private final UserRepository users;
    private final SalonRepository salons;
    private final UserCustomRoleRepository customAssignments;
    private final CustomRoleRepository customRoles;
    private final StudentProgressRepository progressRepo;
    private final EnrolmentEventRepository events;
    private final AccessRules access;
    private final Notifier notifier;
    private final EmailService email;
    private final BillingService billing;
    private final AuditLogService audit;
    private final JwtTokenProvider tokens;
    private final JsonMapper json;

    // ------------------------------------------------------------------ reading

    private static volatile SchoolMembershipRepository registry;

    @jakarta.annotation.PostConstruct
    void register() {
        registry = memberships;
    }

    /** True when the person holds the role at a school that isn't their current one (for static checks). */
    static boolean holdsElsewhere(User u, Long salonId, Role role) {
        SchoolMembershipRepository r = registry;
        if (r == null || u == null || u.getUserId() == null || salonId == null) return false;
        return r.findByUserIdAndSalonId(u.getUserId(), salonId)
                .filter(m -> m.getStatus() == SchoolMembership.Status.ACTIVE && m.getRoles().contains(role)).isPresent();
    }

    static Long salonOf(User u) {
        return u.getSalon() == null ? null : u.getSalon().getSalonId();
    }

    static Set<Role> schoolRoles(Collection<Role> roles) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        if (roles != null) for (Role r : roles) if (!PERSONAL.contains(r)) out.add(r);
        return out;
    }

    /** "ROLE_STYLIST=12,ROLE_MANAGER=3" → map. */
    static Map<Role, Long> parseCustom(String s) {
        Map<Role, Long> out = new EnumMap<>(Role.class);
        if (s == null || s.isBlank()) return out;
        for (String part : s.split(",")) {
            String[] kv = part.split("=");
            if (kv.length != 2) continue;
            try {
                out.put(Role.valueOf(kv[0].trim()), Long.valueOf(kv[1].trim()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    static String formatCustom(Map<Role, Long> m) {
        StringJoiner j = new StringJoiner(",");
        m.forEach((r, id) -> j.add(r.name() + "=" + id));
        String s = j.toString();
        return s.isEmpty() ? null : s;
    }

    /** The main school role, for showing: manager over stylist over student. */
    static Role mainRole(Collection<Role> roles) {
        for (Role r : List.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT)) if (roles != null && roles.contains(r)) return r;
        return null;
    }

    /** What the role is called at this school: the custom role's name, or the built-in name. */
    String roleName(Role base, Long customRoleId, Salon salon) {
        if (customRoleId != null) {
            Optional<CustomRole> c = customRoles.findById(customRoleId);
            if (c.isPresent()) return c.get().getName();
        }
        if (base == null) return "Member";
        boolean school = salon != null && StandardRoles.isSchool(salon);
        return switch (base) {
            case ROLE_MANAGER -> school ? "School Director" : "Salon manager";
            case ROLE_STYLIST -> school ? "Instructor" : "Stylist";
            case ROLE_STUDENT -> "Student";
            case ROLE_CLIENT -> "Client";
            case ROLE_ADMIN -> "Admin";
        };
    }

    private String roleNameOf(SchoolMembership m, Salon s) {
        Role main = mainRole(m.getRoles());
        return roleName(main, main == null ? null : parseCustom(m.getCustomRoles()).get(main), s);
    }

    private String liveRoleName(User u) {
        Role main = mainRole(u.getRoles());
        Long custom = main == null ? null : customAssignments.findByUserIdAndBaseRole(u.getUserId(), main).map(UserCustomRole::getCustomRoleId).orElse(null);
        return roleName(main, custom, u.getSalon());
    }

    /** Roles a person holds at a school: their live roles at their current school, else the membership's. */
    public Set<Role> rolesAt(User u, Long salonId) {
        if (Objects.equals(salonOf(u), salonId)) return schoolRoles(u.getRoles());
        return memberships.findByUserIdAndSalonId(u.getUserId(), salonId)
                .filter(m -> m.getStatus() == SchoolMembership.Status.ACTIVE)
                .map(m -> schoolRoles(m.getRoles())).orElse(Set.of());
    }

    /** True when the person has an active place at the school (their current one or another). */
    public boolean memberOf(User u, Long salonId) {
        if (u == null || salonId == null) return false;
        if (Objects.equals(salonOf(u), salonId)) return true;
        return memberships.findByUserIdAndSalonId(u.getUserId(), salonId).map(m -> m.getStatus() == SchoolMembership.Status.ACTIVE).orElse(false);
    }

    /** Progress rows of students at a school they're not working in now (read-only copies). */
    public Map<Long, StudentProgress> keptProgress(Long salonId, Collection<Long> studentIds) {
        Map<Long, StudentProgress> out = new HashMap<>();
        if (salonId == null || studentIds == null || studentIds.isEmpty()) return out;
        for (SchoolMembership m : memberships.findByUserIdInAndStatus(studentIds, SchoolMembership.Status.ACTIVE)) {
            if (!salonId.equals(m.getSalonId()) || m.getKeptProgress() == null) continue;
            StudentProgress sp = readProgress(m.getKeptProgress());
            if (sp != null) out.put(m.getUserId(), sp);
        }
        return out;
    }

    /** The name of the school a person works in now, for "Now at …". */
    public String currentSchoolName(User u) {
        return u.getSalon() == null ? null : u.getSalon().getName();
    }

    private StudentProgress readProgress(String s) {
        try {
            return json.readValue(s, StudentProgress.class);
        } catch (RuntimeException e) {
            log.warn("Could not read a kept student record: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    // ------------------------------------------------------------------ my schools

    /** The person's schools and their open invites. */
    @Transactional
    public Map<String, Object> mine() {
        UserPrincipal p = access.current();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("User not found"));
        Long current = salonOf(u);
        if (current != null && !AccessRules.isAdmin(p) && memberships.findByUserIdAndSalonId(u.getUserId(), current).isEmpty()) snapshot(u, false);
        List<Map<String, Object>> schools = new ArrayList<>();
        List<Map<String, Object>> invites = new ArrayList<>();
        for (SchoolMembership m : memberships.findByUserIdOrderByIdAsc(u.getUserId())) {
            Salon s = salons.findById(m.getSalonId()).orElse(null);
            if (s == null) continue;
            boolean isCurrent = m.getSalonId().equals(current);
            if (m.getStatus() == SchoolMembership.Status.ACTIVE || isCurrent) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("salonId", s.getSalonId());
                r.put("name", s.getName());
                r.put("salonType", s.getSalonType() == null ? null : s.getSalonType().toString());
                r.put("current", isCurrent);
                r.put("roleName", isCurrent ? liveRoleName(u) : roleNameOf(m, s));
                schools.add(r);
            } else if (m.getStatus() == SchoolMembership.Status.INVITED) {
                invites.add(inviteJson(m, s));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("currentSalonId", current);
        out.put("schools", schools);
        out.put("invites", invites);
        return out;
    }

    private Map<String, Object> inviteJson(SchoolMembership m, Salon s) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", m.getId());
        r.put("salonId", s.getSalonId());
        r.put("salonName", s.getName());
        r.put("roleName", roleNameOf(m, s));
        r.put("invitedByName", m.getInvitedByName());
        r.put("invitedAt", m.getInvitedAt());
        return r;
    }

    // ------------------------------------------------------------------ switching

    /** Works in another of the person's schools from now on, and returns a new sign-in. */
    @Transactional
    public AuthResponse switchTo(Long salonId) {
        UserPrincipal p = access.current();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("User not found"));
        if (Objects.equals(salonOf(u), salonId)) return auth(u);
        SchoolMembership m = memberships.findByUserIdAndSalonId(u.getUserId(), salonId)
                .filter(x -> x.getStatus() == SchoolMembership.Status.ACTIVE)
                .orElseThrow(() -> new AccessDeniedException("You aren't part of that school"));
        String from = currentSchoolName(u);
        moveTo(u, m);
        log("SCHOOL_SWITCHED", "Switched from " + Objects.toString(from, "no school") + " to " + u.getSalon().getName(), u, p);
        return auth(u);
    }

    AuthResponse auth(User u) {
        return AuthResponse.builder().token(tokens.generateToken(new UserPrincipal(u))).tokenType("Bearer")
                .expiresInMs(tokens.getExpirationMs()).user(UserResponse.fromEntity(u)).build();
    }

    /** Keeps a copy of the person's current school (roles, custom roles, approval, a student's progress) in its row. */
    SchoolMembership snapshot(User u, boolean takeProgress) {
        Long from = salonOf(u);
        if (from == null) return null;
        SchoolMembership cur = memberships.findByUserIdAndSalonId(u.getUserId(), from)
                .orElseGet(() -> SchoolMembership.builder().userId(u.getUserId()).salonId(from).createdAt(Instant.now()).build());
        if (cur.getStatus() == null || cur.getStatus() == SchoolMembership.Status.INVITED || cur.getStatus() == SchoolMembership.Status.DECLINED) {
            cur.setStatus(SchoolMembership.Status.ACTIVE);
        }
        Set<Role> now = schoolRoles(u.getRoles());
        if (cur.getRoles() == null || !new HashSet<>(cur.getRoles()).equals(new HashSet<>(now))) cur.setRoles(new HashSet<>(now));
        cur.setActiveRole(u.getActiveRole() != null && !PERSONAL.contains(u.getActiveRole()) ? u.getActiveRole() : null);
        cur.setNeedsApproval(u.getNeedsApproval());
        Map<Role, Long> custom = new EnumMap<>(Role.class);
        for (UserCustomRole a : customAssignments.findByUserId(u.getUserId())) custom.put(a.getBaseRole(), a.getCustomRoleId());
        cur.setCustomRoles(formatCustom(custom));
        if (takeProgress) {
            progressRepo.findById(u.getUserId()).ifPresent(sp -> {
                if (sp.getSalonId() == null) sp.setSalonId(from);
                cur.setKeptProgress(json.writeValueAsString(sp));
                progressRepo.delete(sp);
                progressRepo.flush();
            });
        }
        return memberships.save(cur);
    }

    /** Swaps the person's account to another of their schools. */
    void moveTo(User u, SchoolMembership target) {
        snapshot(u, true);
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (Role r : u.getRoles()) if (PERSONAL.contains(r)) roles.add(r);
        roles.addAll(target.getRoles());
        u.setRoles(new HashSet<>(roles));
        u.setSalon(salons.getReferenceById(target.getSalonId()));
        Role active = target.getActiveRole() != null && roles.contains(target.getActiveRole()) ? target.getActiveRole() : mainRole(roles);
        if (active == null && !roles.isEmpty()) active = roles.iterator().next();
        u.setActiveRole(active);
        u.setNeedsApproval(target.getNeedsApproval());

        customAssignments.deleteAll(customAssignments.findByUserId(u.getUserId()));
        customAssignments.flush();
        parseCustom(target.getCustomRoles()).forEach((base, id) -> {
            if (roles.contains(base) && customRoles.existsById(id)) {
                customAssignments.save(UserCustomRole.builder().userId(u.getUserId()).baseRole(base).customRoleId(id)
                        .assignedByName("Switching school").assignedAt(java.time.LocalDateTime.now()).build());
            }
        });

        if (target.getKeptProgress() != null) {
            StudentProgress sp = readProgress(target.getKeptProgress());
            if (sp != null) {
                sp.setStudentUserId(u.getUserId());
                sp.setSalonId(target.getSalonId());
                progressRepo.save(sp);
            }
            target.setKeptProgress(null);
        }
        target.setStatus(SchoolMembership.Status.ACTIVE);
        memberships.save(target);
        users.save(u);
    }

    // ------------------------------------------------------------------ inviting

    public record InviteInput(String email, String role, Long customRoleId, Long salonId, String programme, LocalDate startDate) {}

    /** Invites someone who already has an account to this school. They join only when they accept. */
    @Transactional
    public Map<String, Object> invite(InviteInput in) {
        UserPrincipal p = access.current();
        boolean admin = AccessRules.isAdmin(p);
        Long salonId = admin && in.salonId() != null ? in.salonId() : p.getSalonId();
        if (salonId == null) throw new IllegalArgumentException("Choose the school to invite them to");
        Salon salon = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("School not found"));
        Role base = parseRole(in.role());
        requireCanGive(p, base);
        Long custom = checkCustom(base, in.customRoleId(), salonId);

        String mail = in.email() == null ? "" : in.email().trim().toLowerCase(Locale.ROOT);
        if (mail.isEmpty()) throw new IllegalArgumentException("Enter their email");
        User u = users.findByEmail(mail).orElseThrow(() -> new IllegalArgumentException(
                "No Vela Muse account uses this email. Add them as a new person instead."));
        if ("DELETED".equals(u.getAuthProvider()) || u.getDeletedAt() != null) throw new IllegalArgumentException("This account was deleted by its owner");
        if (u.hasRole(Role.ROLE_ADMIN)) throw new IllegalArgumentException("Admins already see every school");
        if (Objects.equals(p.getUserId(), u.getUserId())) throw new IllegalArgumentException("You can't invite yourself");
        if (Objects.equals(salonOf(u), salonId) && !schoolRoles(u.getRoles()).isEmpty()) {
            throw new IllegalArgumentException(u.getFullName() + " is already part of " + salon.getName());
        }
        SchoolMembership m = memberships.findByUserIdAndSalonId(u.getUserId(), salonId).orElse(null);
        if (m != null && m.getStatus() == SchoolMembership.Status.ACTIVE && !Objects.equals(salonOf(u), salonId)) {
            throw new IllegalArgumentException(u.getFullName() + " is already part of " + salon.getName());
        }
        if (m == null) m = SchoolMembership.builder().userId(u.getUserId()).salonId(salonId).createdAt(Instant.now()).build();
        m.setStatus(SchoolMembership.Status.INVITED);
        m.setRoles(new HashSet<>(Set.of(base)));
        m.setActiveRole(base);
        m.setCustomRoles(custom == null ? null : formatCustom(Map.of(base, custom)));
        m.setNeedsApproval(null);
        m.setKeptProgress(null);
        m.setProgramme(base == Role.ROLE_STUDENT ? clean(in.programme(), 80) : null);
        m.setStartDate(base == Role.ROLE_STUDENT ? in.startDate() : null);
        m.setInviteToken(newToken());
        m.setInvitedByUserId(p.getUserId());
        m.setInvitedByName(p.getFullName());
        m.setInvitedAt(Instant.now());
        m.setAnsweredAt(null);
        m.setEndedAt(null);
        m.setEndedByName(null);
        memberships.save(m);

        String roleName = roleName(base, custom, salon);
        String link = billing.webAddress() + "/school-invite/" + m.getInviteToken();
        notifier.inboxAt(salonId, u.getUserId(), "SCHOOL_INVITE", "Invite from " + salon.getName(),
                p.getFullName() + " invited you to join " + salon.getName() + " as " + roleName + ". Accept or decline it on your home screen.", "invites");
        boolean emailed = email.send(EmailService.SCHOOL_INVITE, u.getEmail(), Map.of(
                "name", StudentIntakeService.firstName(u.getFullName()), "inviterName", p.getFullName(), "salonName", salon.getName(),
                "roleName", roleName, "inviteLink", link), salonId);
        log("SCHOOL_INVITED", "Invited to " + salon.getName() + " as " + roleName, u, p);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("membershipId", m.getId());
        out.put("fullName", u.getFullName());
        out.put("roleName", roleName);
        out.put("emailed", emailed);
        out.put("message", "Invite sent to " + u.getFullName() + ". They join " + salon.getName() + " when they accept.");
        return out;
    }

    private static Role parseRole(String raw) {
        String r = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!r.startsWith("ROLE_")) r = "ROLE_" + r;
        try {
            Role role = Role.valueOf(r);
            if (PERSONAL.contains(role)) throw new IllegalArgumentException("Choose a school role");
            return role;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose a school role");
        }
    }

    private void requireCanGive(UserPrincipal p, Role base) {
        if (AccessRules.isAdmin(p)) return;
        boolean team = AccessRules.can(p, Permission.TEAM_MANAGE);
        boolean students = AccessRules.can(p, Permission.STUDENTS_MANAGE);
        if (base == Role.ROLE_STUDENT ? !(team || students) : !team) {
            throw new AccessDeniedException("Your role doesn't allow adding people to the school");
        }
        if (!AccessRules.MANAGER_ASSIGNABLE.contains(base)) throw new AccessDeniedException("Only an admin can add a manager or director");
    }

    private Long checkCustom(Role base, Long customRoleId, Long salonId) {
        if (customRoleId == null) return null;
        CustomRole c = customRoles.findById(customRoleId).orElseThrow(() -> new IllegalArgumentException("That role no longer exists"));
        if (c.getBaseRole() != base || (c.getSalonId() != null && !c.getSalonId().equals(salonId))) {
            throw new IllegalArgumentException("That role isn't one of this school's roles");
        }
        return c.getId();
    }

    private static String newToken() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    private static String clean(String s, int max) {
        if (s == null) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        if (t.length() > max) throw new IllegalArgumentException("Keep it under " + max + " characters");
        return t;
    }

    // ------------------------------------------------------------------ answering an invite

    /** Accepts one of my invites. Returns a new sign-in when it moved me to that school. */
    @Transactional
    public Map<String, Object> accept(Long id) {
        UserPrincipal p = access.current();
        SchoolMembership m = memberships.findById(id).filter(x -> x.getUserId().equals(p.getUserId()))
                .orElseThrow(() -> new IllegalArgumentException("Invite not found"));
        User u = users.findById(p.getUserId()).orElseThrow();
        return doAccept(u, m);
    }

    @Transactional
    public void decline(Long id) {
        UserPrincipal p = access.current();
        SchoolMembership m = memberships.findById(id).filter(x -> x.getUserId().equals(p.getUserId()))
                .orElseThrow(() -> new IllegalArgumentException("Invite not found"));
        doDecline(users.findById(p.getUserId()).orElseThrow(), m);
    }

    /** The invite behind an email link, for the page that shows it (no sign-in needed). */
    @Transactional(readOnly = true)
    public Map<String, Object> byToken(String token) {
        SchoolMembership m = byTokenOrThrow(token);
        Salon s = salons.findById(m.getSalonId()).orElseThrow(() -> new IllegalArgumentException("School not found"));
        User u = users.findById(m.getUserId()).orElseThrow();
        Map<String, Object> r = inviteJson(m, s);
        r.remove("id");
        r.put("name", u.getFullName());
        r.put("email", mask(u.getEmail()));
        r.put("status", m.getStatus().name());
        return r;
    }

    @Transactional
    public Map<String, Object> acceptByToken(String token) {
        SchoolMembership m = byTokenOrThrow(token);
        if (m.getStatus() != SchoolMembership.Status.INVITED) throw new IllegalArgumentException("This invite was already answered");
        Map<String, Object> out = doAccept(users.findById(m.getUserId()).orElseThrow(), m);
        out.remove("auth"); // the link isn't a sign-in
        return out;
    }

    @Transactional
    public void declineByToken(String token) {
        SchoolMembership m = byTokenOrThrow(token);
        if (m.getStatus() != SchoolMembership.Status.INVITED) throw new IllegalArgumentException("This invite was already answered");
        doDecline(users.findById(m.getUserId()).orElseThrow(), m);
    }

    private SchoolMembership byTokenOrThrow(String token) {
        if (token == null || token.length() < 20 || token.length() > 64) throw new IllegalArgumentException("This invite link isn't valid");
        return memberships.findByInviteToken(token).orElseThrow(() -> new IllegalArgumentException("This invite link isn't valid or was already used"));
    }

    static String mask(String mail) {
        if (mail == null || !mail.contains("@")) return mail;
        int at = mail.indexOf('@');
        return mail.charAt(0) + "•••" + mail.substring(at);
    }

    private Map<String, Object> doAccept(User u, SchoolMembership m) {
        if (m.getStatus() != SchoolMembership.Status.INVITED) throw new IllegalArgumentException("This invite was already answered");
        Salon s = salons.findById(m.getSalonId()).orElseThrow(() -> new IllegalArgumentException("School not found"));
        if (!u.isActive() && !offByStudentStatus(u)) {
            throw new IllegalArgumentException("Your account is turned off. Ask " + s.getName() + " or Vela Muse support to turn it on.");
        }
        boolean student = m.getRoles().contains(Role.ROLE_STUDENT);
        LocalDate today = LocalDate.now(); // the school's day is set again when its records change
        if (student) {
            StudentProgress sp = StudentProgress.builder().studentUserId(u.getUserId()).salonId(s.getSalonId())
                    .status(EnrolmentStatus.ACTIVE).statusSince(today).statusByName(m.getInvitedByName())
                    .statusReason("Joined by invite").programme(m.getProgramme()).startDate(m.getStartDate()).updatedAt(Instant.now()).build();
            m.setKeptProgress(json.writeValueAsString(sp));
            events.save(EnrolmentEvent.builder().studentUserId(u.getUserId()).salonId(s.getSalonId()).toStatus(EnrolmentStatus.ACTIVE)
                    .reason("Joined by invite").byUserId(m.getInvitedByUserId()).byName(m.getInvitedByName()).at(Instant.now()).build());
        }
        m.setStatus(SchoolMembership.Status.ACTIVE);
        m.setAnsweredAt(Instant.now());
        m.setInviteToken(null);
        memberships.save(m);

        // Move straight there when they have nothing current where they are now.
        boolean move = salonOf(u) == null || schoolRoles(u.getRoles()).isEmpty() || !u.isActive() || pastStudentOnly(u);
        if (move) {
            moveTo(u, m);
            if (!u.isActive()) {
                u.setActive(true);
                users.save(u);
            }
        } else {
            snapshot(u, false); // so they can switch back
        }
        log("SCHOOL_JOINED", "Accepted the invite to " + s.getName(), u, null);
        if (m.getInvitedByUserId() != null) {
            notifier.inboxAt(s.getSalonId(), m.getInvitedByUserId(), "SCHOOL_INVITE", u.getFullName() + " joined " + s.getName(),
                    u.getFullName() + " accepted your invite.", "team");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", s.getSalonId());
        out.put("salonName", s.getName());
        out.put("switched", move);
        out.put("message", move ? "You've joined " + s.getName() + "." : "You've joined " + s.getName() + ". Switch to it with the school picker.");
        if (move) out.put("auth", auth(u));
        return out;
    }

    private void doDecline(User u, SchoolMembership m) {
        if (m.getStatus() != SchoolMembership.Status.INVITED) throw new IllegalArgumentException("This invite was already answered");
        m.setStatus(SchoolMembership.Status.DECLINED);
        m.setAnsweredAt(Instant.now());
        m.setInviteToken(null);
        memberships.save(m);
        String school = salons.findById(m.getSalonId()).map(Salon::getName).orElse("the school");
        log("SCHOOL_DECLINED", "Declined the invite to " + school, u, null);
        if (m.getInvitedByUserId() != null) {
            notifier.inboxAt(m.getSalonId(), m.getInvitedByUserId(), "SCHOOL_INVITE", u.getFullName() + " declined",
                    u.getFullName() + " declined the invite to " + school + ".", "team");
        }
    }

    private boolean offByStudentStatus(User u) {
        return progressRepo.findById(u.getUserId()).map(sp -> Boolean.TRUE.equals(sp.getAccountOffByStatus())).orElse(false);
    }

    private boolean pastStudentOnly(User u) {
        Set<Role> sr = schoolRoles(u.getRoles());
        if (!sr.equals(EnumSet.of(Role.ROLE_STUDENT))) return false;
        return EnrolmentService.statusOf(u, progressRepo.findById(u.getUserId()).orElse(null)).past();
    }

    // ------------------------------------------------------------------ the school's side

    /** People who belong to this school but are working in another one now, and open invites (for Team). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> others(Long salonIdOrNull) {
        UserPrincipal p = access.current();
        Long salonId = schoolFor(p, salonIdOrNull);
        if (!AccessRules.isAdmin(p) && !AccessRules.can(p, Permission.TEAM_MANAGE) && !AccessRules.can(p, Permission.STUDENTS_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow seeing the team");
        }
        Salon here = salons.findById(salonId).orElse(null);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchoolMembership m : memberships.findBySalonIdAndStatusIn(salonId,
                List.of(SchoolMembership.Status.ACTIVE, SchoolMembership.Status.INVITED))) {
            User u = users.findById(m.getUserId()).orElse(null);
            if (u == null || (m.getStatus() == SchoolMembership.Status.ACTIVE && Objects.equals(salonOf(u), salonId))) continue;
            Role main = mainRole(m.getRoles());
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("membershipId", m.getId());
            r.put("userId", u.getUserId());
            r.put("fullName", u.getFullName());
            r.put("email", u.getEmail());
            r.put("avatarUrl", u.getAvatarUrl());
            r.put("status", m.getStatus().name());
            r.put("role", main == null ? null : main.name());
            r.put("customRoleId", main == null ? null : parseCustom(m.getCustomRoles()).get(main));
            r.put("roleName", roleNameOf(m, here));
            r.put("nowAt", m.getStatus() == SchoolMembership.Status.ACTIVE ? currentSchoolName(u) : null);
            r.put("invitedByName", m.getInvitedByName());
            r.put("invitedAt", m.getInvitedAt());
            out.add(r);
        }
        out.sort(Comparator.comparing(r -> Objects.toString(r.get("fullName"), ""), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private Long schoolFor(UserPrincipal p, Long salonId) {
        if (AccessRules.isAdmin(p)) {
            if (salonId == null) throw new IllegalArgumentException("Choose a school");
            return salonId;
        }
        if (p.getSalonId() == null) throw new IllegalArgumentException("You aren't part of a school");
        return p.getSalonId();
    }

    private SchoolMembership manageable(Long membershipId) {
        UserPrincipal p = access.current();
        SchoolMembership m = memberships.findById(membershipId).orElseThrow(() -> new IllegalArgumentException("Not found"));
        if (!AccessRules.isAdmin(p) && !m.getSalonId().equals(p.getSalonId())) throw new AccessDeniedException("This person belongs to another school");
        Role main = mainRole(m.getRoles());
        if (main != null) requireCanGive(p, main);
        return m;
    }

    /** Changes the role of someone whose place here isn't their current school. */
    @Transactional
    public Map<String, Object> changeRole(Long membershipId, String role, Long customRoleId) {
        UserPrincipal p = access.current();
        SchoolMembership m = manageable(membershipId);
        User u = users.findById(m.getUserId()).orElseThrow();
        if (Objects.equals(salonOf(u), m.getSalonId())) throw new IllegalArgumentException("Change their role on their Team page");
        Role base = parseRole(role);
        requireCanGive(p, base);
        Long custom = checkCustom(base, customRoleId, m.getSalonId());
        m.setRoles(new HashSet<>(Set.of(base)));
        m.setActiveRole(base);
        m.setCustomRoles(custom == null ? null : formatCustom(Map.of(base, custom)));
        memberships.save(m);
        Salon s = salons.findById(m.getSalonId()).orElse(null);
        log("SCHOOL_ROLE_CHANGED", "Role at " + (s == null ? "the school" : s.getName()) + " set to " + roleName(base, custom, s), u, p);
        return Map.of("roleName", roleName(base, custom, s));
    }

    /**
     * Ends someone's place at this school (or cancels an invite). Their account and their other schools stay. When
     * this is the school they work in now, they move to another of their schools.
     */
    @Transactional
    public Map<String, Object> end(Long membershipId) {
        UserPrincipal p = access.current();
        SchoolMembership m = manageable(membershipId);
        User u = users.findById(m.getUserId()).orElseThrow();
        if (Objects.equals(p.getUserId(), u.getUserId())) throw new IllegalArgumentException("You can't remove yourself");
        Salon s = salons.findById(m.getSalonId()).orElse(null);
        String school = s == null ? "the school" : s.getName();
        if (m.getStatus() == SchoolMembership.Status.INVITED) {
            m.setStatus(SchoolMembership.Status.ENDED);
            m.setInviteToken(null);
            m.setEndedAt(Instant.now());
            m.setEndedByName(p.getFullName());
            memberships.save(m);
            log("SCHOOL_INVITE_CANCELLED", "Invite to " + school + " cancelled", u, p);
            return Map.of("message", "Invite cancelled");
        }
        if (Objects.equals(salonOf(u), m.getSalonId())) {
            SchoolMembership other = memberships.findByUserIdAndStatus(u.getUserId(), SchoolMembership.Status.ACTIVE).stream()
                    .filter(x -> !x.getSalonId().equals(m.getSalonId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(school + " is " + u.getFullName()
                            + "'s only school. Change their role or turn their account off on their Team page."));
            moveTo(u, other);
            if (pastStudentOnly(u) && u.isActive()) {
                // Only a past student where they are now: the account goes back off, as when they finished there.
                u.setActive(false);
                progressRepo.findById(u.getUserId()).ifPresent(sp -> {
                    sp.setAccountOffByStatus(true);
                    progressRepo.save(sp);
                });
                users.save(u);
            }
            // moveTo saved this school's copy; it ends here.
            SchoolMembership here = memberships.findByUserIdAndSalonId(u.getUserId(), m.getSalonId()).orElseThrow();
            here.setStatus(SchoolMembership.Status.ENDED);
            here.setEndedAt(Instant.now());
            here.setEndedByName(p.getFullName());
            memberships.save(here);
        } else {
            m.setStatus(SchoolMembership.Status.ENDED);
            m.setEndedAt(Instant.now());
            m.setEndedByName(p.getFullName());
            memberships.save(m);
        }
        log("SCHOOL_LEFT", "Place at " + school + " ended", u, p);
        notifier.inboxAt(m.getSalonId(), u.getUserId(), "SCHOOL", "Your place at " + school + " ended",
                p.getFullName() + " ended your place at " + school + ". Your account and your other schools stay as they are.", "home");
        return Map.of("message", u.getFullName() + " is no longer part of " + school);
    }

    /** The Admin puts someone in a school straight away, with no invite. */
    @Transactional
    public Map<String, Object> adminLink(Long userId, Long salonId, String role, Long customRoleId) {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p)) throw new AccessDeniedException("Only the Admin can link people to a school directly");
        User u = users.findById(userId).orElseThrow(() -> new IllegalArgumentException("User not found"));
        Salon s = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("School not found"));
        if (u.hasRole(Role.ROLE_ADMIN)) throw new IllegalArgumentException("Admins already see every school");
        Role base = parseRole(role);
        Long custom = checkCustom(base, customRoleId, salonId);
        if (Objects.equals(salonOf(u), salonId) && !schoolRoles(u.getRoles()).isEmpty()) {
            throw new IllegalArgumentException(u.getFullName() + " is already part of " + s.getName());
        }
        SchoolMembership m = memberships.findByUserIdAndSalonId(userId, salonId)
                .orElseGet(() -> SchoolMembership.builder().userId(userId).salonId(salonId).createdAt(Instant.now()).build());
        if (m.getStatus() == SchoolMembership.Status.ACTIVE) throw new IllegalArgumentException(u.getFullName() + " is already part of " + s.getName());
        m.setStatus(SchoolMembership.Status.INVITED); // accepted below on their behalf
        m.setRoles(new HashSet<>(Set.of(base)));
        m.setActiveRole(base);
        m.setCustomRoles(custom == null ? null : formatCustom(Map.of(base, custom)));
        m.setInvitedByUserId(p.getUserId());
        m.setInvitedByName(p.getFullName());
        m.setInvitedAt(Instant.now());
        memberships.save(m);
        log("SCHOOL_LINKED", "Linked to " + s.getName() + " as " + roleName(base, custom, s) + " by the Admin", u, p);
        Map<String, Object> out = doAccept(u, m);
        out.remove("auth");
        notifier.inboxAt(salonId, u.getUserId(), "SCHOOL", "You're now part of " + s.getName(),
                "The Admin added you to " + s.getName() + " as " + roleName(base, custom, s) + ".", "home");
        return out;
    }

    /** Every school a person belongs to, for the Admin's view of them. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> schoolsOf(Long userId) {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getUserId(), userId)) access.requireCanView(userId);
        User u = users.findById(userId).orElseThrow(() -> new IllegalArgumentException("User not found"));
        List<Map<String, Object>> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        if (u.getSalon() != null && !schoolRoles(u.getRoles()).isEmpty()) {
            seen.add(salonOf(u));
            Map<String, Object> cur = new LinkedHashMap<>(Map.of("salonId", salonOf(u), "name", u.getSalon().getName(), "roleName", liveRoleName(u),
                    "status", "ACTIVE", "current", true));
            // its row, if they belong to more than one school (so the Admin can end it; they move to another school)
            memberships.findByUserIdAndSalonId(userId, salonOf(u)).filter(m -> m.getStatus() == SchoolMembership.Status.ACTIVE)
                    .ifPresent(m -> cur.put("membershipId", m.getId()));
            out.add(cur);
        }
        for (SchoolMembership m : memberships.findByUserIdOrderByIdAsc(userId)) {
            if (seen.contains(m.getSalonId()) || m.getStatus() == SchoolMembership.Status.DECLINED) continue;
            Salon s = salons.findById(m.getSalonId()).orElse(null);
            if (s == null) continue;
            out.add(Map.of("salonId", s.getSalonId(), "name", s.getName(), "roleName", roleNameOf(m, s), "status", m.getStatus().name(), "current", false,
                    "membershipId", m.getId()));
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private void log(String action, String what, User target, UserPrincipal by) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.USER_MANAGEMENT, action, what,
                    by == null ? target.getUserId() : by.getUserId(), by == null ? target.getEmail() : by.getEmail(),
                    by == null ? target.getFullName() : by.getFullName(),
                    by == null || by.getActiveRole() == null ? null : by.getActiveRole().name(),
                    "User", String.valueOf(target.getUserId()), target.getFullName(), null, null, true);
        } catch (RuntimeException ignored) {
            // The change is saved; a missing log line must not undo it.
        }
    }
}
