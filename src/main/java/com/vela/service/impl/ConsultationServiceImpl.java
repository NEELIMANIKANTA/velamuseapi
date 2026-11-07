package com.vela.service.impl;

import com.vela.entity.ChairStationRecord;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.SalonChairSettings;
import com.vela.repository.ChairStationRecordRepository;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.SalonChairSettingsRepository;
import com.vela.security.UserPrincipal;
import com.vela.service.ConsultationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/**
 * Access rules:
 * <ul>
 *   <li>Admin: every salon.</li>
 *   <li>Manager / stylist / student: their own salon only.</li>
 *   <li>Client: only consultations with their own email; cannot change chairs.</li>
 * </ul>
 * Salon id 0 is used for chairs / settings of users without a salon.
 */
@Service
public class ConsultationServiceImpl implements ConsultationService {

    private static final int DEFAULT_CHAIR_COUNT = 6;
    private static final int MAX_CHAIRS = 32;

    private final ConsultationRecordRepository consultations;
    private final ChairStationRecordRepository chairs;
    private final SalonChairSettingsRepository chairSettings;
    private final JsonMapper json;

    public ConsultationServiceImpl(ConsultationRecordRepository consultations,
                                   ChairStationRecordRepository chairs,
                                   SalonChairSettingsRepository chairSettings,
                                   ObjectProvider<JsonMapper> jsonMapper) {
        this.consultations = consultations;
        this.chairs = chairs;
        this.chairSettings = chairSettings;
        this.json = jsonMapper.getIfAvailable(() -> JsonMapper.builder().build());
    }

    // ------------------------------------------------------------------ consultations

    @Override
    @Transactional
    public Map<String, Object> saveConsultation(Map<String, Object> caseJson, UserPrincipal p) {
        requireUser(p);
        String id = str(caseJson.get("id"));
        if (id == null || id.isBlank() || id.length() > 64) {
            throw new IllegalArgumentException("Consultation 'id' is required (max 64 characters)");
        }
        String clientEmail = Optional.ofNullable(str(caseJson.get("clientEmail"))).map(String::trim).orElse("");
        Long salonId = toLong(caseJson.get("salonId"));

        if (isAdmin(p)) {
            // any salon
        } else if (isStaff(p)) {
            if (salonId == null) salonId = p.getSalonId();
            if (!Objects.equals(salonId, p.getSalonId())) {
                throw new AccessDeniedException("You can only save consultations for your own salon");
            }
        } else {
            if (!clientEmail.equalsIgnoreCase(p.getUsername())) {
                throw new AccessDeniedException("You can only save your own consultations");
            }
        }

        Optional<ConsultationRecord> existing = consultations.findById(id);
        if (existing.isPresent() && !isAdmin(p) && !canSee(existing.get(), p)) {
            throw new AccessDeniedException("This consultation belongs to another salon");
        }

        ConsultationRecord record = existing.orElseGet(() ->
                ConsultationRecord.builder().id(id).createdByUserId(p.getUserId()).build());
        record.setSalonId(salonId);
        record.setClientEmail(clientEmail.toLowerCase(Locale.ROOT));
        record.setStylistId(toLong(caseJson.get("stylistId")));
        record.setStatus(truncate(str(caseJson.get("status")), 40));
        record.setPayload(json.writeValueAsString(caseJson));
        consultations.save(record);
        return caseJson;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listConsultations(Long salonId, String clientEmail, UserPrincipal p) {
        requireUser(p);
        List<ConsultationRecord> rows;

        if (!isAdmin(p) && !isStaff(p)) {
            // Clients: their own history only.
            if (clientEmail != null && !clientEmail.isBlank() && !clientEmail.trim().equalsIgnoreCase(p.getUsername())) {
                throw new AccessDeniedException("You can only view your own consultations");
            }
            rows = consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(p.getUsername());
        } else if (clientEmail != null && !clientEmail.isBlank()) {
            rows = consultations.findByClientEmailIgnoreCaseOrderByCreatedAtDesc(clientEmail.trim());
            if (!isAdmin(p)) rows = rows.stream().filter(r -> Objects.equals(r.getSalonId(), p.getSalonId())).toList();
        } else if (isAdmin(p)) {
            rows = salonId == null ? consultations.findAllByOrderByCreatedAtDesc()
                    : consultations.findBySalonIdOrderByCreatedAtDesc(salonId);
        } else {
            if (salonId != null && !salonId.equals(p.getSalonId())) {
                throw new AccessDeniedException("You can only view consultations for your own salon");
            }
            rows = p.getSalonId() == null ? consultations.findBySalonIdIsNullOrderByCreatedAtDesc()
                    : consultations.findBySalonIdOrderByCreatedAtDesc(p.getSalonId());
        }
        return rows.stream().map(r -> readJson(r.getPayload())).filter(Objects::nonNull).toList();
    }

    private boolean canSee(ConsultationRecord r, UserPrincipal p) {
        if (isAdmin(p)) return true;
        if (isStaff(p)) return Objects.equals(r.getSalonId(), p.getSalonId());
        return r.getClientEmail() != null && r.getClientEmail().equalsIgnoreCase(p.getUsername());
    }

    // ------------------------------------------------------------------ chairs

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getChairStations(Long salonId, UserPrincipal p) {
        long key = chairSalonKey(salonId, p);
        return chairs.findBySalonIdOrderByChairNumberAsc(key).stream()
                .map(r -> readJson(r.getPayload())).filter(Objects::nonNull).toList();
    }

    @Override
    @Transactional
    public Map<String, Object> saveChairStation(int chairNumber, Long salonId, Map<String, Object> stationJson,
                                                UserPrincipal p) {
        requireStaffOrAdmin(p);
        if (chairNumber < 1 || chairNumber > MAX_CHAIRS) {
            throw new IllegalArgumentException("chairNumber must be between 1 and " + MAX_CHAIRS);
        }
        long key = chairSalonKey(salonId, p);
        Map<String, Object> body = new LinkedHashMap<>(stationJson);
        body.put("chairNumber", chairNumber);

        ChairStationRecord record = chairs.findBySalonIdAndChairNumber(key, chairNumber)
                .orElseGet(() -> ChairStationRecord.builder().salonId(key).chairNumber(chairNumber).build());
        record.setPayload(json.writeValueAsString(body));
        chairs.save(record);
        return body;
    }

    @Override
    @Transactional(readOnly = true)
    public int getChairCount(Long salonId, UserPrincipal p) {
        long key = chairSalonKey(salonId, p);
        return chairSettings.findById(key).map(SalonChairSettings::getChairCount).orElse(DEFAULT_CHAIR_COUNT);
    }

    @Override
    @Transactional
    public int setChairCount(Long salonId, int count, UserPrincipal p) {
        requireUser(p);
        if (!isAdmin(p) && !hasRole(p, Role.ROLE_MANAGER)) {
            throw new AccessDeniedException("Only salon managers and admins can change the chair count");
        }
        long key = chairSalonKey(salonId, p);
        int clamped = Math.max(1, Math.min(MAX_CHAIRS, count));
        chairSettings.save(SalonChairSettings.builder().salonId(key).chairCount(clamped).build());
        return clamped;
    }

    /** Admin may pick any salon (default 0); everyone else is pinned to their own salon. */
    private long chairSalonKey(Long requested, UserPrincipal p) {
        requireUser(p);
        if (isAdmin(p)) return requested != null ? requested : 0L;
        Long own = p.getSalonId();
        if (requested != null && requested != 0L && !requested.equals(own)) {
            throw new AccessDeniedException("You can only access chairs in your own salon");
        }
        return own != null ? own : 0L;
    }

    // ------------------------------------------------------------------ helpers

    private static void requireUser(UserPrincipal p) {
        if (p == null) throw new AccessDeniedException("Authentication required");
    }

    private static void requireStaffOrAdmin(UserPrincipal p) {
        requireUser(p);
        if (!isAdmin(p) && !isStaff(p)) throw new AccessDeniedException("Only salon staff can update chairs");
    }

    private static boolean hasRole(UserPrincipal p, Role role) {
        return p.getAuthorities().stream().anyMatch(a -> role.name().equals(a.getAuthority()));
    }

    private static boolean isAdmin(UserPrincipal p) {
        return hasRole(p, Role.ROLE_ADMIN);
    }

    private static boolean isStaff(UserPrincipal p) {
        return hasRole(p, Role.ROLE_MANAGER) || hasRole(p, Role.ROLE_STYLIST) || hasRole(p, Role.ROLE_STUDENT);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJson(String payload) {
        try {
            return json.readValue(payload, Map.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static Long toLong(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
