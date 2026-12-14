package com.vela.messaging;

import com.vela.academy.ServiceCounter;
import com.vela.academy.StudentClass;
import com.vela.academy.StudentClassMemberRepository;
import com.vela.academy.StudentClassRepository;
import com.vela.catalog.BookingRepository;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.mail.EmailService;
import com.vela.notify.Notifier;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Announcements and reminders from a school or salon: to the app inbox and phones of the chosen people, and
 * optionally by email to staff and students. Clients get the app notification only (emailing clients needs an
 * unsubscribe option and belongs with marketing).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessagingService {

    static final int MAX_DAYS_AHEAD = 60;

    private final BusinessMessageRepository messages;
    private final UserRepository users;
    private final SalonRepository salons;
    private final StudentClassRepository classes;
    private final StudentClassMemberRepository members;
    private final BookingRepository bookings;
    private final Notifier notifier;
    private final EmailService email;
    private final ServiceCounter counter;
    private final AccessRules access;

    private UserPrincipal sender() {
        UserPrincipal p = access.current();
        if (!AccessRules.can(p, Permission.MESSAGES_SEND)) {
            throw new AccessDeniedException("Your role doesn't allow sending announcements");
        }
        if (p.getSalonId() == null) throw new AccessDeniedException("Your account isn't linked to a business");
        return p;
    }

    /** Managers, directors and admins reach everyone; stylist-based roles (instructors) reach students only. */
    private static boolean wide(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.has(p, Role.ROLE_MANAGER);
    }

    private static Set<Role> rolesOf(User u) {
        return u.getRoles() == null ? Set.of() : u.getRoles();
    }

    private static boolean staff(User u) {
        Set<Role> r = rolesOf(u);
        return r.contains(Role.ROLE_MANAGER) || r.contains(Role.ROLE_STYLIST);
    }

    private static boolean student(User u) {
        return rolesOf(u).contains(Role.ROLE_STUDENT) && !staff(u);
    }

    private static boolean usable(User u) {
        return u != null && u.isActive() && u.getDeletedAt() == null;
    }

    /** The people a message reaches, without the sender. */
    List<User> recipients(Long salonId, BusinessMessage.Audience audience, Long classId, Long senderId) {
        Map<Long, User> out = new LinkedHashMap<>();
        if (audience == BusinessMessage.Audience.CLASS) {
            for (var m : members.findByClassId(classId)) {
                users.findById(m.getStudentUserId()).filter(MessagingService::usable).ifPresent(u -> out.put(u.getUserId(), u));
            }
        } else {
            boolean wantStaff = audience == BusinessMessage.Audience.EVERYONE || audience == BusinessMessage.Audience.STAFF;
            boolean wantStudents = audience == BusinessMessage.Audience.EVERYONE || audience == BusinessMessage.Audience.STUDENTS;
            boolean wantClients = audience == BusinessMessage.Audience.EVERYONE || audience == BusinessMessage.Audience.CLIENTS;
            for (User u : users.findAll()) {
                if (!usable(u) || u.getSalon() == null || !salonId.equals(u.getSalon().getSalonId())) continue;
                Set<Role> r = rolesOf(u);
                if (r.contains(Role.ROLE_ADMIN)) continue;
                if ((wantStaff && staff(u)) || (wantStudents && student(u))
                        || (wantClients && r.contains(Role.ROLE_CLIENT) && !staff(u) && !student(u))) {
                    out.put(u.getUserId(), u);
                }
            }
            if (wantClients) {
                for (Long id : bookings.clientIdsAtSalon(salonId)) {
                    if (out.containsKey(id)) continue;
                    users.findById(id).filter(MessagingService::usable).filter(u -> !staff(u) && !student(u))
                            .ifPresent(u -> out.put(u.getUserId(), u));
                }
            }
        }
        out.remove(senderId);
        return new ArrayList<>(out.values());
    }

    private StudentClass classOf(Long salonId, Long classId) {
        if (classId == null) throw new IllegalArgumentException("Choose a class");
        StudentClass c = classes.findById(classId).orElseThrow(() -> new IllegalArgumentException("Class not found"));
        if (!Objects.equals(c.getSalonId(), salonId)) throw new AccessDeniedException("That class is at another business");
        return c;
    }

    private BusinessMessage.Audience audienceOf(String raw, UserPrincipal p) {
        BusinessMessage.Audience a;
        try {
            a = BusinessMessage.Audience.valueOf(raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose who gets the message");
        }
        if (!wide(p) && a != BusinessMessage.Audience.STUDENTS && a != BusinessMessage.Audience.CLASS) {
            throw new AccessDeniedException("Instructors can send messages to students or a class");
        }
        return a;
    }

    /** How many people (and email addresses) a message would reach, shown before sending. */
    @Transactional(readOnly = true)
    public Map<String, Object> count(String audience, Long classId) {
        UserPrincipal p = sender();
        BusinessMessage.Audience a = audienceOf(audience, p);
        if (a == BusinessMessage.Audience.CLASS) classOf(p.getSalonId(), classId);
        List<User> to = recipients(p.getSalonId(), a, classId, p.getUserId());
        long emails = to.stream().filter(u -> !rolesOf(u).contains(Role.ROLE_CLIENT) || staff(u) || student(u))
                .filter(u -> u.getEmail() != null).count();
        return Map.of("people", to.size(), "emails", emails);
    }

    /** What the sender may choose: the audiences and the business's classes. */
    @Transactional(readOnly = true)
    public Map<String, Object> options() {
        UserPrincipal p = sender();
        Salon s = salons.findById(p.getSalonId()).orElseThrow();
        boolean school = "ACADEMY".equalsIgnoreCase(s.getSalonType()) || "HYBRID".equalsIgnoreCase(s.getSalonType());
        List<String> audiences = new ArrayList<>();
        if (wide(p)) audiences.addAll(List.of("EVERYONE", "STAFF"));
        if (school || !classes.findBySalonIdOrderByNameAsc(p.getSalonId()).isEmpty()) audiences.addAll(List.of("STUDENTS", "CLASS"));
        else if (!wide(p)) audiences.add("STUDENTS");
        if (wide(p)) audiences.add("CLIENTS");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("audiences", audiences);
        m.put("school", school);
        m.put("timeZone", counter.zone(p.getSalonId()).getId());
        m.put("classes", classes.findBySalonIdOrderByNameAsc(p.getSalonId()).stream()
                .map(c -> Map.<String, Object>of("id", c.getId(), "name", c.getName())).toList());
        return m;
    }

    public record SendInput(String audience, Long classId, String title, String body, Boolean email, String sendAt) {
    }

    @Transactional
    public Map<String, Object> create(SendInput in) {
        UserPrincipal p = sender();
        BusinessMessage.Audience a = audienceOf(in.audience(), p);
        String className = null;
        if (a == BusinessMessage.Audience.CLASS) className = classOf(p.getSalonId(), in.classId()).getName();
        String title = in.title() == null ? "" : in.title().trim();
        String body = in.body() == null ? "" : in.body().trim();
        if (title.length() < 2) throw new IllegalArgumentException("Write a title");
        if (title.length() > 120) throw new IllegalArgumentException("The title can be at most 120 characters");
        if (body.length() > 1000) throw new IllegalArgumentException("The message can be at most 1000 characters");
        ZoneId zone = counter.zone(p.getSalonId());
        LocalDateTime sendAtUtc = null;
        if (in.sendAt() != null && !in.sendAt().isBlank()) {
            LocalDateTime local;
            try {
                local = LocalDateTime.parse(in.sendAt().trim());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Choose a valid date and time");
            }
            ZonedDateTime when = local.atZone(zone);
            ZonedDateTime now = ZonedDateTime.now(zone);
            if (when.isBefore(now.minusMinutes(1))) throw new IllegalArgumentException("That time has already passed");
            if (when.isAfter(now.plusDays(MAX_DAYS_AHEAD))) {
                throw new IllegalArgumentException("Schedule it at most " + MAX_DAYS_AHEAD + " days ahead");
            }
            if (when.isAfter(now.plusMinutes(1))) sendAtUtc = when.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
        User me = users.findById(p.getUserId()).orElseThrow();
        BusinessMessage m = messages.save(BusinessMessage.builder().salonId(p.getSalonId()).senderUserId(p.getUserId())
                .senderName(me.getFullName()).audience(a).classId(a == BusinessMessage.Audience.CLASS ? in.classId() : null)
                .className(className).title(title).body(body.isEmpty() ? null : body).byEmail(Boolean.TRUE.equals(in.email()))
                .sendAtUtc(sendAtUtc).status(BusinessMessage.Status.SCHEDULED).build());
        if (sendAtUtc == null) deliver(m);
        return json(m);
    }

    /** Sends to the inbox and phones, and by email if asked. */
    void deliver(BusinessMessage m) {
        List<User> to = recipients(m.getSalonId(), m.getAudience(), m.getClassId(), m.getSenderUserId());
        Salon s = salons.findById(m.getSalonId()).orElse(null);
        String salonName = s != null ? s.getName() : "";
        int emails = 0;
        for (User u : to) {
            notifier.inbox(u.getUserId(), "MESSAGE", m.getTitle(), m.getBody() == null ? "From " + m.getSenderName() : m.getBody(), "");
            boolean clientOnly = rolesOf(u).contains(Role.ROLE_CLIENT) && !staff(u) && !student(u);
            if (Boolean.TRUE.equals(m.getByEmail()) && !clientOnly && u.getEmail() != null) {
                Map<String, String> vars = new HashMap<>();
                vars.put("name", u.getFullName() == null ? "there" : u.getFullName());
                vars.put("title", m.getTitle());
                vars.put("message", m.getBody() == null ? "" : m.getBody());
                vars.put("senderName", Objects.toString(m.getSenderName(), ""));
                vars.put("salonName", salonName);
                if (email.send(EmailService.BUSINESS_MESSAGE, u.getEmail(), vars, m.getSalonId())) emails++;
            }
        }
        m.setStatus(BusinessMessage.Status.SENT);
        m.setSentAtUtc(LocalDateTime.now(ZoneOffset.UTC));
        m.setRecipients(to.size());
        m.setEmails(emails);
        messages.save(m);
        log.info("Business message {} from salon {} sent to {} people ({} emails)", m.getId(), m.getSalonId(), to.size(), emails);
    }

    /** Scheduled reminders that are due. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    @Transactional
    public void sendDue() {
        for (BusinessMessage m : messages.findByStatusAndSendAtUtcLessThanEqual(BusinessMessage.Status.SCHEDULED,
                LocalDateTime.now(ZoneOffset.UTC))) {
            try {
                deliver(m);
            } catch (RuntimeException e) {
                log.warn("Scheduled message {} not sent: {}", m.getId(), e.getMessage());
            }
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        UserPrincipal p = sender();
        return messages.findTop100BySalonIdOrderByIdDesc(p.getSalonId()).stream()
                .filter(m -> wide(p) || Objects.equals(m.getSenderUserId(), p.getUserId()))
                .map(this::json).toList();
    }

    @Transactional
    public Map<String, Object> cancel(Long id) {
        UserPrincipal p = sender();
        BusinessMessage m = messages.findById(id).orElseThrow(() -> new IllegalArgumentException("Message not found"));
        if (!Objects.equals(m.getSalonId(), p.getSalonId()) || (!wide(p) && !Objects.equals(m.getSenderUserId(), p.getUserId()))) {
            throw new AccessDeniedException("You can't change this message");
        }
        if (m.getStatus() != BusinessMessage.Status.SCHEDULED) throw new IllegalArgumentException("Only messages not sent yet can be cancelled");
        m.setStatus(BusinessMessage.Status.CANCELLED);
        return json(messages.save(m));
    }

    Map<String, Object> json(BusinessMessage m) {
        ZoneId zone = counter.zone(m.getSalonId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.getId());
        out.put("title", m.getTitle());
        out.put("body", m.getBody());
        out.put("audience", m.getAudience());
        out.put("classId", m.getClassId());
        out.put("className", m.getClassName());
        out.put("email", Boolean.TRUE.equals(m.getByEmail()));
        out.put("status", m.getStatus());
        out.put("senderName", m.getSenderName());
        out.put("sendAt", m.getSendAtUtc() == null ? null
                : m.getSendAtUtc().atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime().toString());
        out.put("sentAt", m.getSentAtUtc() == null ? null
                : m.getSentAtUtc().atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime().toString());
        out.put("recipients", m.getRecipients());
        out.put("emails", m.getEmails());
        return out;
    }
}
