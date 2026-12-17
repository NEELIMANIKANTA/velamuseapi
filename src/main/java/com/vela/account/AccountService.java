package com.vela.account;

import com.vela.academy.*;
import com.vela.catalog.*;
import com.vela.entity.*;
import com.vela.leave.LeaveRequest;
import com.vela.leave.LeaveRequestRepository;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.notify.NotificationRepository;
import com.vela.notify.SmsSender;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserDeviceRepository;
import com.vela.repository.UserRepository;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * The signed-in person's own account: text-message choices, a copy of their data, and deleting
 * the account (app-store rule; California's CCPA/CPRA "right to delete" and "right to know").
 * <p>
 * Deleting keeps one anonymous placeholder row so salon records that point at the person still
 * make sense. What is kept and why:
 * <ul>
 *   <li>Signed consultation records: the salon's record of a chemical/hair service the client
 *       signed for (kept for legal and safety reasons). Unsigned drafts are deleted.</li>
 *   <li>Past bookings, with the name and phone removed (the salon's business records).</li>
 *   <li>The security audit log.</li>
 * </ul>
 * Everything else that is the person's own is deleted.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

    public static final String DELETED_DOMAIN = "deleted.invalid";

    private final UserRepository users;
    private final UserDeviceRepository devices;
    private final BookingRepository bookings;
    private final ServiceReviewRepository reviews;
    private final WaitlistRepository waitlist;
    private final CatalogService catalog;
    private final ConsultationRecordRepository consultations;
    private final LeaveRequestRepository leaves;
    private final StudentMentorRepository mentors;
    private final com.vela.school.MentorAssignService mentorAssign;
    private final PracticeSubmissionRepository practice;
    private final LessonAssignmentRepository assignments;
    private final VideoAssetRepository videos;
    private final VideoStore videoStore;
    private final com.vela.home.InspirationService inspiration;
    private final com.vela.devicelock.DeviceUnlockService deviceUnlock;
    private final NotificationRepository notifications;
    private final com.vela.notify.PushTokenRepository pushTokens;
    private final AuditLogService audit;
    private final com.vela.security.AppleSignInService appleSignIn;
    private final JsonMapper json;

    // ------------------------------------------------------------------ text messages

    public record MessagingInput(String phone, Boolean reminders, Boolean offers, String countryCode, Boolean tips,
                                 Boolean emailOffers, Boolean whatsappOffers, String birthday) {}

    @Transactional(readOnly = true)
    public Map<String, Object> messaging(Long userId) {
        return messagingJson(user(userId));
    }

    /**
     * Turning a text option on records consent for the number on the profile at that moment
     * (time and number). Changing the number turns both options off until the person agrees again.
     */
    @Transactional
    public Map<String, Object> saveMessaging(Long userId, MessagingInput in) {
        User u = user(userId);
        if (in.countryCode() != null && !in.countryCode().isBlank()) {
            String cc = "+" + in.countryCode().replaceAll("\\D", "");
            if (!cc.matches("\\+[1-9]\\d{0,3}")) throw new IllegalArgumentException("Choose a country code");
            u.setCountryCode(cc);
        }
        if (in.phone() != null) {
            String trimmed = in.phone().trim();
            if (trimmed.isEmpty()) {
                u.setPhone(null);
            } else {
                String e164 = SmsSender.toE164(u.getCountryCode(), trimmed);
                if (e164 == null) {
                    throw new IllegalArgumentException("+1".equals(u.getCountryCode())
                            ? "Enter a 10-digit US or Canada mobile number, like (415) 555-0134"
                            : "Enter a valid mobile number for " + u.getCountryCode());
                }
                u.setPhone(trimmed);
            }
        }
        String number = SmsSender.toE164(u.getCountryCode(), u.getPhone());
        boolean numberChanged = u.getSmsConsentPhone() != null && !u.getSmsConsentPhone().equals(number);
        if (numberChanged) {
            u.setSmsReminders(false);
            u.setSmsOffers(false);
        }
        if (u.getWhatsappConsentPhone() != null && !u.getWhatsappConsentPhone().equals(number)) {
            u.setWhatsappOffers(false);
            u.setWhatsappConsentPhone(null);
        }
        if (in.emailOffers() != null) u.setEmailOffers(in.emailOffers());
        if (in.whatsappOffers() != null) {
            if (in.whatsappOffers() && number == null) throw new IllegalArgumentException("Add your mobile number first");
            if (in.whatsappOffers() && !u.wantsWhatsappOffers()) {
                u.setWhatsappConsentAt(LocalDateTime.now());
                u.setWhatsappConsentPhone(number);
            }
            u.setWhatsappOffers(in.whatsappOffers());
        }
        if (in.birthday() != null) u.setBirthdayMd(birthdayMd(in.birthday()));
        boolean turningOn = Boolean.TRUE.equals(in.reminders()) && !u.wantsSmsReminders()
                || Boolean.TRUE.equals(in.offers()) && !u.wantsSmsOffers();
        if ((Boolean.TRUE.equals(in.reminders()) || Boolean.TRUE.equals(in.offers())) && number == null) {
            throw new IllegalArgumentException("Add your mobile number first");
        }
        if (in.reminders() != null) u.setSmsReminders(in.reminders());
        if (in.offers() != null) u.setSmsOffers(in.offers());
        if (in.tips() != null) u.setWeeklyTips(in.tips());
        if (turningOn) {
            u.setSmsConsentAt(LocalDateTime.now());
            u.setSmsConsentPhone(number);
        } else if (numberChanged) {
            u.setSmsConsentPhone(null);
        }
        return messagingJson(users.save(u));
    }

    private Map<String, Object> messagingJson(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phone", u.getPhone());
        m.put("countryCode", u.getCountryCode() == null || u.getCountryCode().isBlank() ? "+1" : u.getCountryCode());
        m.put("reminders", u.wantsSmsReminders());
        m.put("offers", u.wantsSmsOffers());
        m.put("tips", u.wantsWeeklyTips());
        m.put("consentAt", u.getSmsConsentAt());
        m.put("textingAvailable", true);
        m.put("emailOffers", u.wantsEmailOffers());
        m.put("whatsappOffers", u.wantsWhatsappOffers());
        m.put("whatsappConsentAt", u.getWhatsappConsentAt());
        m.put("birthday", u.getBirthdayMd());
        return m;
    }

    /** "MM-DD" from "MM-DD", "YYYY-MM-DD" or blank (clears it). */
    static String birthdayMd(String raw) {
        String t = raw.trim();
        if (t.isEmpty()) return null;
        if (t.matches("\\d{4}-\\d{2}-\\d{2}")) t = t.substring(5);
        if (!t.matches("\\d{2}-\\d{2}")) throw new IllegalArgumentException("Enter the birthday as month and day");
        int mo = Integer.parseInt(t.substring(0, 2)), d = Integer.parseInt(t.substring(3));
        if (mo < 1 || mo > 12 || d < 1 || d > java.time.Month.of(mo).maxLength()) {
            throw new IllegalArgumentException("Enter a real birthday");
        }
        return t;
    }

    // ------------------------------------------------------------------ copy of my data

    /** Everything VELA holds about this person, as plain JSON (CCPA "right to know"). */
    @Transactional(readOnly = true)
    public Map<String, Object> export(Long userId) {
        User u = user(userId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportedAt", LocalDateTime.now(ZoneOffset.UTC).toString() + "Z");
        out.put("about", "Your VELA MUSE data. Dates and times are in UTC unless a salon time zone is given.");

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("userId", u.getUserId());
        profile.put("fullName", u.getFullName());
        profile.put("email", u.getEmail());
        profile.put("countryCode", u.getCountryCode());
        profile.put("phone", u.getPhone());
        profile.put("roles", u.getRoles());
        profile.put("salon", u.getSalon() != null ? u.getSalon().getName() : null);
        profile.put("signInMethod", u.getAuthProvider());
        profile.put("createdAt", u.getCreatedAt());
        profile.put("licenseNumber", u.getLicenseNumber());
        profile.put("licenseState", u.getLicenseState());
        profile.put("licenseExpiry", u.getLicenseExpiry());
        profile.put("hasProfilePhoto", u.getAvatarUrl() != null && !u.getAvatarUrl().isBlank());
        out.put("profile", profile);
        out.put("textMessages", messagingJson(u));

        out.put("devices", devices.findByUserOrderByLastLoginAtDesc(u).stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("deviceName", d.getDeviceName());
            m.put("deviceModel", d.getDeviceModel());
            m.put("deviceType", d.getDeviceType());
            m.put("lastLoginAt", d.getLastLoginAt());
            return m;
        }).toList());

        out.put("bookings", bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(userId).stream().map(b -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingId", b.getId());
            m.put("service", b.getServiceName());
            m.put("price", b.getPrice());
            m.put("salon", b.getSalonName());
            m.put("stylist", b.getStylistName());
            m.put("date", b.getBookingDate().toString());
            m.put("time", b.getStartTime().toString());
            m.put("status", b.getStatus());
            m.put("noShow", b.isNoShow());
            m.put("lateCancel", b.isLateCancel());
            m.put("notes", b.getNotes());
            m.put("createdAt", b.getCreatedAt());
            return m;
        }).toList());

        out.put("reviews", reviews.findByClientUserId(userId).stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("service", r.getServiceName());
            m.put("rating", r.getRating());
            m.put("text", r.getText());
            m.put("createdAt", r.getCreatedAt());
            return m;
        }).toList());

        out.put("waitlist", waitlist.findByClientUserIdOrderByDateAscCreatedAtAsc(userId).stream().map(w -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("service", w.getServiceName());
            m.put("salon", w.getSalonName());
            m.put("date", w.getDate().toString());
            m.put("status", w.getStatus());
            return m;
        }).toList());

        out.put("consultations", consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(u.getEmail()).stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("consultationId", c.getId());
            m.put("status", c.getStatus());
            m.put("signedAt", c.getSignedAt());
            m.put("createdAt", c.getCreatedAt());
            m.put("record", parse(c.getPayload()));
            return m;
        }).toList());

        out.put("leaveRequests", leaves.findByUserIdOrderByStartDateDesc(userId).stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", l.getStartDate().toString());
            m.put("to", l.getEndDate().toString());
            m.put("type", l.getType());
            m.put("reason", l.getReason());
            m.put("status", l.getStatus());
            m.put("decisionNote", l.getDecisionNote());
            return m;
        }).toList());

        out.put("practiceVideos", practice.findByStudentUserIdOrderByCreatedAtDesc(userId).stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", s.getTitle());
            m.put("status", s.getStatus());
            m.put("grade", s.getGrade());
            m.put("feedback", s.getFeedback());
            m.put("gradedBy", s.getGradedByName());
            m.put("createdAt", s.getCreatedAt());
            return m;
        }).toList());

        out.put("lessons", assignments.findByStudentUserIdOrderByCreatedAtDesc(userId).stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("lessonId", a.getLessonId());
            m.put("dueDate", a.getDueDate());
            m.put("completed", a.getCompletedAt() != null);
            return m;
        }).toList());

        out.put("notifications", notifications.findByUserIdOrderByCreatedAtDesc(userId).stream().map(n -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", n.getTitle());
            m.put("body", n.getBody());
            m.put("createdAt", n.getCreatedAt());
            return m;
        }).toList());
        return out;
    }

    private Object parse(String payload) {
        if (payload == null) return null;
        try {
            return json.readValue(payload, Map.class);
        } catch (RuntimeException e) {
            return payload;
        }
    }

    // ------------------------------------------------------------------ delete my account

    /** What deleting would do, shown to the person before they confirm. */
    @Transactional(readOnly = true)
    public Map<String, Object> deletePreview(Long userId) {
        User u = user(userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("blockedReason", blockedReason(u));
        LocalDate today = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        m.put("upcomingBookings", bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(userId).stream()
                .filter(b -> b.getStatus() == Booking.Status.CONFIRMED && !b.getBookingDate().isBefore(today)).count());
        m.put("signedConsultationsKept", consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(u.getEmail()).stream()
                .filter(c -> c.getSignedAt() != null).count());
        return m;
    }

    /** Why this account can't be deleted yet, or null. */
    String blockedReason(User u) {
        if (u.hasRole(Role.ROLE_ADMIN) && users.countOtherActiveWithRole(Role.ROLE_ADMIN, u.getUserId()) == 0) {
            return "You're the only admin. Make someone else an admin before deleting your account.";
        }
        if (u.hasRole(Role.ROLE_STYLIST) || u.hasRole(Role.ROLE_MANAGER)) {
            long upcoming = bookings.findByStylistIdAndStatusAndBookingDateGreaterThanEqual(u.getUserId(),
                    Booking.Status.CONFIRMED, LocalDate.now(ZoneOffset.UTC).minusDays(1)).size();
            if (upcoming > 0) {
                return "You have " + upcoming + " upcoming client booking" + (upcoming == 1 ? "" : "s")
                        + ". Ask your manager to move them to another stylist first.";
            }
        }
        return null;
    }

    @Transactional
    public void delete(Long userId, String confirm, String ip) {
        if (!"DELETE".equals(confirm == null ? null : confirm.trim())) {
            throw new IllegalArgumentException("Type DELETE to confirm");
        }
        User u = user(userId);
        String blocked = blockedReason(u);
        if (blocked != null) throw new IllegalArgumentException(blocked);
        String email = u.getEmail();

        // Upcoming visits: cancel them (frees the time for the waitlist and tells the stylist).
        LocalDate fromDay = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        for (Booking b : bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(userId)) {
            if (b.getStatus() == Booking.Status.CONFIRMED && !b.getBookingDate().isBefore(fromDay)) {
                try {
                    catalog.setStatus(b.getId(), Booking.Status.CANCELLED, true);
                } catch (RuntimeException e) {
                    log.warn("Could not cancel booking {} while deleting an account: {}", b.getId(), e.getMessage());
                }
            }
        }
        // Past visits stay for the salon's books, without the person's name, phone or notes.
        for (Booking b : bookings.findByClientUserIdOrderByBookingDateDescStartTimeDesc(userId)) {
            b.setClientName("Deleted client");
            b.setClientPhone(null);
            b.setNotes(null);
            bookings.save(b);
        }
        reviews.deleteAll(reviews.findByClientUserId(userId));
        waitlist.deleteForClient(userId);
        inspiration.deleteAllFor(userId);
        deviceUnlock.deleteAllFor(userId);

        // Consultations as the client: unsigned drafts go; signed records stay with the salon.
        for (ConsultationRecord c : consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(email)) {
            if (c.getSignedAt() == null) consultations.delete(c);
        }

        // Staff / student records that are only the person's own.
        leaves.deleteAll(leaves.findByUserIdOrderByStartDateDesc(userId));
        mentors.findById(userId).ifPresent(mentors::delete);
        users.findById(userId).ifPresent(mentorAssign::beforeDelete);
        mentors.deleteAll(mentors.findByMentorUserId(userId));
        for (PracticeSubmission s : practice.findByStudentUserIdOrderByCreatedAtDesc(userId)) {
            String videoId = s.getVideoId();
            practice.delete(s);
            if (videoId != null) deletePracticeVideo(videoId, userId);
        }
        assignments.deleteAll(assignments.findByStudentUserIdOrderByCreatedAtDesc(userId));
        notifications.deleteForUser(userId);
        pushTokens.deleteForUser(userId);
        devices.deleteAll(devices.findByUserOrderByLastLoginAtDesc(u));

        // Sign in with Apple: revoke this app's access (App Store guideline 5.1.1(v)).
        if (u.getAppleRefreshToken() != null) {
            if (!appleSignIn.revoke(u.getAppleRefreshToken())) {
                log.warn("Apple sign-in for account {} could not be revoked (key not set or Apple refused)", userId);
            }
            u.setAppleRefreshToken(null);
        }

        // The anonymous placeholder.
        u.setEmail("deleted-" + userId + "@" + DELETED_DOMAIN);
        u.setFullName("Deleted user");
        u.setPhone(null);
        u.setAvatarUrl(null);
        u.setPasswordHash(null);
        u.setAuthProvider("DELETED");
        u.setProviderId(null);
        u.setLicenseNumber(null);
        u.setLicenseState(null);
        u.setLicenseExpiry(null);
        u.setLicenseVerifiedAt(null);
        u.setLicenseVerifiedBy(null);
        u.setSmsReminders(false);
        u.setSmsOffers(false);
        u.setSmsConsentAt(null);
        u.setSmsConsentPhone(null);
        u.setEmailOffers(false);
        u.setWhatsappOffers(false);
        u.setWhatsappConsentAt(null);
        u.setWhatsappConsentPhone(null);
        u.setBirthdayMd(null);
        u.setActive(false);
        u.setVerified(false);
        u.setDeletedAt(LocalDateTime.now());
        users.save(u);

        audit.log(AuditOperationType.DELETE, AuditCategory.USER_MANAGEMENT, "ACCOUNT_DELETED",
                "A person deleted their own account", userId, null, "Deleted user", null,
                "User", String.valueOf(userId), "Deleted user", ip,
                "Personal data removed; signed consultation records kept", true);
        log.info("Account {} deleted by its owner", userId);
    }

    private void deletePracticeVideo(String videoId, Long ownerId) {
        videos.findById(videoId).ifPresent(v -> {
            if (v.getKind() != VideoAsset.Kind.PRACTICE || !Objects.equals(v.getOwnerUserId(), ownerId)) return;
            try {
                videoStore.delete(v.getStorageKey());
            } catch (RuntimeException e) {
                log.warn("Could not delete a practice video file: {}", e.getClass().getSimpleName());
            }
            videos.delete(v);
        });
    }

    private User user(Long userId) {
        User u = users.findById(userId).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        if (u.getDeletedAt() != null) throw new IllegalArgumentException("This account was deleted");
        return u;
    }
}
