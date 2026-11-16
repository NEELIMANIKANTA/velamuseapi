package com.vela.followup;

import com.vela.entity.ConsultationRecord;
import com.vela.notify.Notifier;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The client's side of the 2-day check-in: what's waiting for an answer, and their 1-5 rating. */
@Service
@RequiredArgsConstructor
public class FollowUpService {

    /** A check-in can be answered for this long after it was sent. */
    static final int ANSWER_DAYS = 30;

    private final ConsultationFollowUpRepository followUps;
    private final ConsultationRecordRepository consultations;
    private final NextVisitService nextVisit;
    private final AccessRules access;
    private final Notifier notifier;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> pending() {
        UserPrincipal p = access.current();
        return followUps.findByClientUserIdAndKindAndRatedAtIsNullAndSentAtAfterOrderBySentAtDesc(
                        p.getUserId(), ConsultationFollowUp.Kind.CHECK_IN, LocalDateTime.now().minusDays(ANSWER_DAYS))
                .stream().map(this::json).toList();
    }

    @Transactional
    public Map<String, Object> rate(Long id, Integer rating, String note) {
        UserPrincipal p = access.current();
        ConsultationFollowUp f = followUps.findById(id).orElseThrow(() -> new IllegalArgumentException("Check-in not found"));
        if (!Objects.equals(f.getClientUserId(), p.getUserId())) throw new AccessDeniedException("This check-in isn't yours");
        if (f.getKind() != ConsultationFollowUp.Kind.CHECK_IN) throw new IllegalArgumentException("Only check-ins can be rated");
        if (f.getRatedAt() != null) throw new IllegalArgumentException("You already rated this visit");
        if (rating == null || rating < 1 || rating > 5) throw new IllegalArgumentException("Choose 1 to 5");
        String clean = note == null || note.isBlank() ? null : note.trim();
        if (clean != null && clean.length() > 300) clean = clean.substring(0, 300);
        f.setRating(rating);
        f.setNote(clean);
        f.setRatedAt(LocalDateTime.now());
        followUps.save(f);

        // A lower rating goes to the stylist, so they can reach out.
        ConsultationRecord r = consultations.findById(f.getConsultationId()).orElse(null);
        if (r != null && r.getStylistId() != null && rating <= 3) {
            Map<String, Object> payload = nextVisit.payload(r);
            String client = Objects.toString(payload.get("clientName"), "A client");
            String service = Objects.toString(payload.get("service"), "their visit");
            notifier.inbox(r.getStylistId(), "CHECKIN", "Client check-in: " + rating + " of 5",
                    client + " rated " + service + " " + rating + " of 5" + (clean != null ? ": \"" + clean + "\"" : ".")
                            + " You may want to reach out.", "consultations");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", f.getId());
        out.put("rating", f.getRating());
        out.put("note", f.getNote());
        out.put("ratedAt", f.getRatedAt());
        return out;
    }

    private Map<String, Object> json(ConsultationFollowUp f) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", f.getId());
        out.put("consultationId", f.getConsultationId());
        ConsultationRecord r = consultations.findById(f.getConsultationId()).orElse(null);
        Map<String, Object> payload = r == null ? Map.of() : nextVisit.payload(r);
        out.put("serviceName", payload.get("service"));
        out.put("stylistName", payload.get("stylistName"));
        out.put("sentAt", f.getSentAt());
        return out;
    }
}
