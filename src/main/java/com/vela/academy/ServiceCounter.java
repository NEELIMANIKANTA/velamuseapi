package com.vela.academy;

import com.vela.config.UsTimeZones;
import com.vela.repository.SalonRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Counts practical services automatically: graded practice (on a mannequin) and real-client
 * consultations a student performed and signed. Each source is counted once; instructors can
 * correct or remove the entry afterwards.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ServiceCounter {

    private final ServiceLogRepository logs;
    private final SalonRepository salons;

    /** Today in the salon's time zone. */
    public LocalDate today(Long salonId) {
        return LocalDate.now(zone(salonId));
    }

    public ZoneId zone(Long salonId) {
        var s = salonId == null ? null : salons.findById(salonId).orElse(null);
        return ZoneId.of(UsTimeZones.orDefault(s != null ? s.getTimeZone() : null));
    }

    /** A graded practice piece with an activity counts as one service on a mannequin. */
    public void fromPractice(PracticeSubmission s, Long graderId, String graderName) {
        if (s.getActivity() == null || s.getActivity().isBlank()) return;
        String key = String.valueOf(s.getId());
        if (logs.findFirstBySourceAndSourceId(ServiceLog.Source.PRACTICE, key).isPresent()) return;
        logs.save(ServiceLog.builder()
                .salonId(s.getSalonId()).studentUserId(s.getStudentUserId()).studentName(s.getStudentName())
                .service(clip(s.getActivity().trim(), 80)).setting(ServiceLog.Setting.MANNEQUIN)
                .performedOn(s.getCreatedAt() != null ? s.getCreatedAt().toLocalDate() : today(s.getSalonId()))
                .quantity(1).source(ServiceLog.Source.PRACTICE).sourceId(key)
                .status(ServiceLog.Status.CONFIRMED).note("Graded practice: " + clip(s.getTitle(), 200))
                .addedByUserId(graderId).addedByName(graderName)
                .confirmedByUserId(graderId).confirmedByName(graderName).confirmedAt(LocalDateTime.now())
                .build());
    }

    /** A student's approved and signed real-client consultation counts as one service with a client. */
    public void fromConsultation(String consultationId, Long salonId, Long studentId, String studentName,
                                 String service, String approverName, Long approverId) {
        fromConsultation(consultationId, salonId, studentId, studentName,
                service == null ? List.of() : List.of(service), approverName, approverId);
    }

    /**
     * A student's approved and signed real-client consultation: each service in it (cut + colour + blow-dry)
     * counts once with a client. Signing again never counts a service twice.
     */
    public void fromConsultation(String consultationId, Long salonId, Long studentId, String studentName,
                                 List<String> services, String approverName, Long approverId) {
        try {
            Set<String> done = new HashSet<>();
            for (ServiceLog l : logs.findBySourceAndSourceId(ServiceLog.Source.CONSULTATION, consultationId)) {
                done.add(TrackingService.key(l.getService()));
            }
            List<String> names = new ArrayList<>();
            for (String s : services == null ? List.<String>of() : services) {
                if (s != null && !s.isBlank() && names.stream().noneMatch(n -> TrackingService.key(n).equals(TrackingService.key(s)))) {
                    names.add(clip(s.trim(), 80));
                }
            }
            if (names.isEmpty()) names.add("Consultation");
            for (String name : names) {
                if (done.contains(TrackingService.key(name))) continue;
                logs.save(ServiceLog.builder()
                        .salonId(salonId).studentUserId(studentId).studentName(studentName)
                        .service(name).setting(ServiceLog.Setting.CLIENT).performedOn(today(salonId))
                        .quantity(1).source(ServiceLog.Source.CONSULTATION).sourceId(consultationId)
                        .status(ServiceLog.Status.CONFIRMED).note("Signed client consultation")
                        .addedByUserId(studentId).addedByName(studentName)
                        .confirmedByUserId(approverId).confirmedByName(approverName).confirmedAt(LocalDateTime.now())
                        .build());
            }
        } catch (RuntimeException e) {
            // Counting must never stop a signature from being saved.
            log.warn("Could not count consultation {} as a service: {}", consultationId, e.getMessage());
        }
    }

    static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
