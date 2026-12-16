package com.vela.service.impl;

import com.vela.entity.ChairStationRecord;
import com.vela.entity.ConsultationAmendment;
import com.vela.entity.ConsultationRecord;
import com.vela.exception.ConsultationLockedException;
import com.vela.model.request.ConsultationAmendRequest;
import com.vela.model.request.ConsultationSignRequest;
import com.vela.controller.StylistLicenseController;
import com.vela.repository.ConsultationAmendmentRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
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

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.vela.billing.BillingService billing;

    private final ConsultationRecordRepository consultations;
    private final ChairStationRecordRepository chairs;
    private final SalonChairSettingsRepository chairSettings;
    private final ConsultationAmendmentRepository amendments;
    private final UserRepository users;
    /** Which students a staff member sees (a school can limit instructors to their own students). */
    @org.springframework.beans.factory.annotation.Autowired
    private com.vela.school.StudentScope scope;
    private final JsonMapper json;

    /** Salon hours and the student daily limit live in the catalog module. */
    private com.vela.catalog.CatalogService catalog;
    private com.vela.repository.SalonRepository salonRepository;

    @org.springframework.beans.factory.annotation.Autowired
    void setCatalog(@org.springframework.context.annotation.Lazy com.vela.catalog.CatalogService catalog,
                    com.vela.repository.SalonRepository salonRepository) {
        this.catalog = catalog;
        this.salonRepository = salonRepository;
    }

    private com.vela.notify.Notifier notifier;

    @org.springframework.beans.factory.annotation.Autowired
    void setNotifier(com.vela.notify.Notifier notifier) {
        this.notifier = notifier;
    }

    /** Counts a student's signed real-client consultation toward their practical totals. */
    private com.vela.academy.ServiceCounter serviceCounter;

    @org.springframework.beans.factory.annotation.Autowired
    void setServiceCounter(com.vela.academy.ServiceCounter serviceCounter) {
        this.serviceCounter = serviceCounter;
    }

    /**
     * Results a supervisor reviews. Once a student sends the consultation for approval, these
     * can only be changed by the supervisor (the student may still add confidence ratings,
     * chair details and the visit time afterwards).
     */
    private static final Set<String> REVIEWED_FIELDS = Set.of(
            "service", "services", "servicePrice", "durationMinutes", "agreedFormula", "conflicts", "clarityScore",
            "summary", "prescribedProducts", "clientSummary", "stylistConclusion", "imageAnalysisNotes", "notes",
            // the analysis written by hand (or edited) when the AI is off or failed
            "issuesPresent", "treatmentSuggestions", "foodAndDietSuggestions", "whatToDoToday", "maintenanceCycle",
            "analysisSource",
            // answers from steps 2-7 that the supervisor can correct
            "conflictResolutions", "textureProfile", "menCutDetails",
            "colorZones", "colorTargetLevel", "applicationOrder");

    public ConsultationServiceImpl(ConsultationRecordRepository consultations,
                                   ChairStationRecordRepository chairs,
                                   SalonChairSettingsRepository chairSettings,
                                   ConsultationAmendmentRepository amendments,
                                   UserRepository users,
                                   ObjectProvider<JsonMapper> jsonMapper) {
        this.users = users;
        this.consultations = consultations;
        this.chairs = chairs;
        this.chairSettings = chairSettings;
        this.amendments = amendments;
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
        // Starting a new consultation needs an active plan when the admin requires subscriptions.
        if (existing.isEmpty() && isStaff(p)) billing.requireFeature(p, "CONSULTATIONS");
        if (existing.isPresent() && !isAdmin(p) && !canSee(existing.get(), p)) {
            throw new AccessDeniedException("This consultation belongs to another salon");
        }
        if (existing.isPresent() && existing.get().getSignedAt() != null) {
            requireUnchangedAgreement(existing.get(), caseJson);
        }

        if (existing.isEmpty() && AccessRules.isStudentOnly(p)) {
            requireUnderStudentDailyLimit(p, salonId);
        }
        if (existing.isPresent() && isSupervised(p)) {
            String st = existing.get().getSupervisionStatus();
            if ("REQUESTED".equals(st) || "APPROVED".equals(st)) {
                Map<String, Object> stored = readJson(existing.get().getPayload());
                if (stored != null) {
                    Map<String, Object> merged = new LinkedHashMap<>(caseJson);
                    for (String k : REVIEWED_FIELDS) {
                        if (stored.containsKey(k)) merged.put(k, stored.get(k));
                        else merged.remove(k);
                    }
                    if (stored.containsKey("supervisorEdited")) merged.put("supervisorEdited", stored.get("supervisorEdited"));
                    caseJson = merged;
                }
            }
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
        return rows.stream().map(this::toCaseJson).filter(Objects::nonNull).toList();
    }

    /** Case JSON as stored, plus the server's signing facts (read-only for the app). */
    private Map<String, Object> toCaseJson(ConsultationRecord r) {
        Map<String, Object> m = readJson(r.getPayload());
        if (m == null) return null;
        m = new LinkedHashMap<>(m);
        m.put("locked", r.getSignedAt() != null);
        if (r.getSupervisionStatus() != null) {
            m.put("supervisionStatus", r.getSupervisionStatus());
            m.put("supervisorName", r.getSupervisorName());
        }
        if (r.getSignedAt() != null) {
            m.put("signedAt", r.getSignedAt());
            m.put("signedByName", r.getSignedByName());
            m.put("clientSignerName", r.getClientSignerName());
            m.put("contentHash", r.getContentHash());
            if (r.getPerformerName() != null) {
                m.put("performerName", r.getPerformerName());
                m.put("performerConfirmedAt", r.getPerformerConfirmedAt());
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ e-signature & lock

    /** Fields that may still change after signing (the service itself, not the agreement). */
    private static final Set<String> AFTER_SIGNING_FIELDS = Set.of(
            "status", "assignedChairNumber", "durationMinutes", "stylistConclusion",
            // display date/time of the visit; the official signing time is signedAt on the record
            "date", "time",
            // the catalog service the visit was booked as (used to book the next visit; added after signing on older records)
            "serviceId",
            // server-provided, never part of the agreement
            "locked", "signedAt", "signedByName", "clientSignerName", "contentHash", "performerName", "performerConfirmedAt");

    private static final int MAX_SIGNATURE_BYTES = 512 * 1024;

    private Map<String, Object> agreementOf(Map<String, Object> caseJson) {
        Map<String, Object> copy = new TreeMap<>(caseJson);
        copy.keySet().removeAll(AFTER_SIGNING_FIELDS);
        return copy;
    }

    private void requireUnchangedAgreement(ConsultationRecord record, Map<String, Object> incoming) {
        Map<String, Object> signed = readJson(record.getSignedPayload());
        if (signed == null) return;
        Map<String, Object> now = agreementOf(incoming);
        Set<String> keys = new TreeSet<>(signed.keySet());
        keys.addAll(now.keySet());
        List<String> changed = keys.stream()
                .filter(k -> !canonical(signed.get(k)).equals(canonical(now.get(k))))
                .toList();
        if (!changed.isEmpty()) {
            throw new ConsultationLockedException("This consultation was signed on " + record.getSignedAt()
                    + " UTC and is locked. Changed fields: " + String.join(", ", changed)
                    + ". Add an amendment instead.");
        }
    }

    @Override
    @Transactional
    public Map<String, Object> signConsultation(String id, ConsultationSignRequest req, UserPrincipal p,
                                                String ip, String device) {
        requireUser(p);
        // Who is the professional signer? Manager, a verified licensed stylist, or, for a
        // student's consultation, the stylist/manager who approved it.
        Long professionalId;
        String professionalName;
        if (hasRole(p, Role.ROLE_MANAGER)) {
            professionalId = p.getUserId();
            professionalName = p.getFullName();
        } else if (isSupervised(p) && hasRole(p, Role.ROLE_STYLIST)) {
            // A stylist whose consultations need approval signs only after someone approved it.
            ConsultationRecord draft = consultations.findById(id).orElse(null);
            if (draft == null || !"APPROVED".equals(draft.getSupervisionStatus())) {
                throw new AccessDeniedException("Your consultations need approval first. Send this one for approval.");
            }
            professionalId = draft.getSupervisorUserId();
            professionalName = draft.getSupervisorName();
        } else if (hasRole(p, Role.ROLE_STYLIST)) {
            if (!StylistLicenseController.isLicensedProfessional(users.findById(p.getUserId()).orElse(null))) {
                throw StylistLicenseController.notLicensed();
            }
            professionalId = p.getUserId();
            professionalName = p.getFullName();
        } else if (AccessRules.isStudentOnly(p)) {
            ConsultationRecord draft = consultations.findById(id).orElse(null);
            if (draft == null || !"APPROVED".equals(draft.getSupervisionStatus())) {
                throw new AccessDeniedException(
                        "A licensed stylist or the salon manager must approve this student consultation first");
            }
            professionalId = draft.getSupervisorUserId();
            professionalName = draft.getSupervisorName();
        } else {
            throw new AccessDeniedException("Only a licensed stylist or the salon manager can sign as the professional");
        }
        if (!req.isPlanConsent() || !req.isEsignConsent()) {
            throw new IllegalArgumentException("The client must agree to the service plan and to signing electronically");
        }
        boolean supervisedSigner = isSupervised(p);
        if (supervisedSigner && !req.isPerformerConfirmed()) {
            throw new IllegalArgumentException("Confirm that you went through the approved plan with the client");
        }
        Map<String, Object> caseJson = req.getConsultation();
        if (!id.equals(str(caseJson.get("id")))) {
            throw new IllegalArgumentException("Consultation id in the body does not match the URL");
        }
        validatePng(req.getClientSignature(), "Client signature");
        validatePng(req.getStylistSignature(), "Stylist signature");

        consultations.findById(id).ifPresent(r -> {
            if (r.getSignedAt() != null) {
                throw new ConsultationLockedException("This consultation was already signed on " + r.getSignedAt() + " UTC");
            }
        });

        // Same salon / client access rules as a normal save; for students the reviewed
        // results come from the approved version, not from the device.
        caseJson = saveConsultation(caseJson, p);
        ConsultationRecord record = consultations.findById(id).orElseThrow();

        LocalDateTime signedAt = LocalDateTime.now();
        Map<String, Object> agreement = agreementOf(caseJson);
        String clientName = req.getClientSignerName().trim();
        record.setSignedAt(signedAt);
        record.setSignedPayload(json.writeValueAsString(agreement));
        record.setSignedByUserId(professionalId);
        record.setSignedByName(professionalName);
        record.setClientSignerName(clientName);
        if (supervisedSigner) {
            record.setPerformerName(p.getFullName());
            record.setPerformerConfirmedAt(signedAt);
        }
        record.setClientSignature(req.getClientSignature().trim());
        record.setStylistSignature(req.getStylistSignature().trim());
        record.setConsentVersion(req.getConsentVersion().trim());
        record.setPhotoConsent(req.isPhotoConsent());
        record.setSignedIp(truncate(ip, 64));
        record.setSignedDevice(truncate(device, 150));
        record.setContentHash(sha256(String.join("|",
                canonical(agreement), clientName, record.getClientSignature(), record.getStylistSignature(),
                record.getConsentVersion(), signedAt.toString())));
        consultations.save(record);
        if (AccessRules.isStudentOnly(p) && serviceCounter != null) {
            serviceCounter.fromConsultation(id, record.getSalonId(), p.getUserId(), p.getFullName(),
                    serviceNames(caseJson), professionalName, professionalId);
        }
        return signatureSummary(record, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> getSignature(String id, UserPrincipal p) {
        requireUser(p);
        ConsultationRecord r = consultations.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found: " + id));
        if (!canSee(r, p)) throw new AccessDeniedException("You can't view this consultation");
        if (r.getSignedAt() == null) throw new IllegalArgumentException("This consultation has not been signed yet");
        Map<String, Object> m = signatureSummary(r, true);
        if (isAdmin(p) || isStaff(p)) {
            m.put("signedIp", r.getSignedIp());
            m.put("signedDevice", r.getSignedDevice());
        }
        return m;
    }

    private Map<String, Object> signatureSummary(ConsultationRecord r, boolean withImages) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("signedAt", r.getSignedAt());
        m.put("signedByName", r.getSignedByName());
        m.put("clientSignerName", r.getClientSignerName());
        if (r.getPerformerName() != null) {
            // three-way record: who did it, who approved it, and the client
            m.put("performerName", r.getPerformerName());
            m.put("performerConfirmedAt", r.getPerformerConfirmedAt());
            m.put("approvedByName", r.getSupervisorName());
            m.put("approvedAt", r.getSupervisionDecidedAt());
        }
        m.put("consentVersion", r.getConsentVersion());
        m.put("photoConsent", Boolean.TRUE.equals(r.getPhotoConsent()));
        m.put("contentHash", r.getContentHash());
        if (withImages) {
            m.put("clientSignature", r.getClientSignature());
            m.put("stylistSignature", r.getStylistSignature());
        }
        return m;
    }

    @Override
    @Transactional
    public List<Map<String, Object>> addAmendment(String id, ConsultationAmendRequest req, UserPrincipal p) {
        requireUser(p);
        ConsultationRecord r = consultations.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found: " + id));
        if (r.getSignedAt() == null) {
            throw new IllegalArgumentException("This consultation is not signed yet; edit it directly");
        }
        boolean professional = hasRole(p, Role.ROLE_STYLIST) || hasRole(p, Role.ROLE_MANAGER);
        if (!professional || !Objects.equals(r.getSalonId(), p.getSalonId())) {
            throw new AccessDeniedException("Only a stylist or manager of this salon can amend a signed consultation");
        }
        amendments.save(ConsultationAmendment.builder()
                .consultationId(id)
                .authorUserId(p.getUserId())
                .authorName(p.getFullName())
                .authorRole(p.getActiveRole() != null ? p.getActiveRole().name() : null)
                .reason(req.getReason().trim())
                .changes(req.getChanges() != null ? json.writeValueAsString(req.getChanges()) : null)
                .build());
        return listAmendments(id, p);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listAmendments(String id, UserPrincipal p) {
        requireUser(p);
        ConsultationRecord r = consultations.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found: " + id));
        if (!canSee(r, p)) throw new AccessDeniedException("You can't view this consultation");
        return amendments.findByConsultationIdOrderByCreatedAtAsc(id).stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("createdAt", a.getCreatedAt());
            m.put("authorName", a.getAuthorName());
            m.put("authorRole", a.getAuthorRole());
            m.put("reason", a.getReason());
            m.put("changes", a.getChanges() != null ? readJson(a.getChanges()) : null);
            return m;
        }).toList();
    }

    // ------------------------------------------------------------------ student supervision

    /**
     * Must this person's consultations be approved before signing? Students always; a stylist when the
     * manager turned "needs approval" on for them. Managers and admins never.
     */
    @Override
    public boolean isSupervised(UserPrincipal p) {
        if (p == null) return false;
        if (AccessRules.isStudentOnly(p)) return true;
        if (isAdmin(p) || hasRole(p, Role.ROLE_MANAGER) || !hasRole(p, Role.ROLE_STYLIST)) return false;
        return users.findById(p.getUserId()).map(com.vela.entity.User::isApprovalRequired).orElse(false);
    }

    private com.vela.roles.PermissionResolver permissionResolver;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPermissionResolver(com.vela.roles.PermissionResolver permissionResolver) {
        this.permissionResolver = permissionResolver;
    }

    /** Everyone in the salon who may approve it: managers, and licensed stylists whose role allows it. */
    private void tellSupervisors(ConsultationRecord r, UserPrincipal p) {
        if (notifier == null || permissionResolver == null || p.getSalonId() == null) return;
        for (com.vela.entity.User u : permissionResolver.staffWith(p.getSalonId(), com.vela.roles.Permission.CONSULT_APPROVE)) {
            if (u.getUserId().equals(p.getUserId())) continue;
            if (!u.hasRole(Role.ROLE_MANAGER) && (!StylistLicenseController.isLicensedProfessional(u) || u.isApprovalRequired())) continue;
            notifier.inbox(u.getUserId(), "CONSULTATION", "Consultation waiting for approval",
                    p.getFullName() + " sent a consultation for your approval.", "supervision");
        }
    }

    @Override
    @Transactional
    public Map<String, Object> requestSupervision(String id, Map<String, Object> caseJson, UserPrincipal p) {
        requireUser(p);
        if (!isStaff(p)) throw new AccessDeniedException("Only salon staff can request supervision");
        if (!id.equals(str(caseJson.get("id")))) {
            throw new IllegalArgumentException("Consultation id in the body does not match the URL");
        }
        consultations.findById(id).ifPresent(r -> {
            if (r.getSignedAt() != null) throw new ConsultationLockedException("This consultation is already signed");
        });
        saveConsultation(caseJson, p); // draft, same salon rules
        ConsultationRecord r = consultations.findById(id).orElseThrow();
        if (!"APPROVED".equals(r.getSupervisionStatus())) {
            r.setSupervisionStatus("REQUESTED");
            r.setSupervisionRequestedBy(p.getUserId());
            r.setSupervisionRequestedByName(p.getFullName());
            r.setSupervisionRequestedAt(LocalDateTime.now());
            r.setSupervisorUserId(null);
            r.setSupervisorName(null);
            r.setSupervisionDecidedAt(null);
            r.setSupervisionNote(null);
            consultations.save(r);
            tellSupervisors(r, p);
        }
        return supervisionOf(r);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> getSupervision(String id, UserPrincipal p) {
        requireUser(p);
        ConsultationRecord r = consultations.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found: " + id));
        if (!canSee(r, p)) throw new AccessDeniedException("You can't view this consultation");
        return supervisionOf(r);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> pendingSupervision(UserPrincipal p) {
        requireSupervisor(p);
        List<ConsultationRecord> rows = isAdmin(p)
                ? consultations.findBySupervisionStatusOrderBySupervisionRequestedAtAsc("REQUESTED")
                : consultations.findBySupervisionStatusAndSalonIdOrderBySupervisionRequestedAtAsc("REQUESTED", p.getSalonId());
        if (!isAdmin(p) && scope.limited(p, p.getSalonId())) {
            // Students' consultations: only this instructor's own students. Stylists' consultations stay for everyone who approves.
            java.util.Set<Long> own = scope.mine(p);
            java.util.Set<Long> students = users.findBySalonIdAndRole(p.getSalonId(), Role.ROLE_STUDENT).stream()
                    .map(com.vela.entity.User::getUserId).collect(java.util.stream.Collectors.toSet());
            rows = rows.stream().filter(r -> !students.contains(r.getCreatedByUserId()) || own.contains(r.getCreatedByUserId())).toList();
        }
        return rows.stream().map(this::supervisionOf).toList();
    }

    @Override
    @Transactional
    public Map<String, Object> decideSupervision(String id, boolean approve, String note, UserPrincipal p) {
        return decideSupervision(id, approve, note, null, p);
    }

    @Override
    @Transactional
    public Map<String, Object> decideSupervision(String id, boolean approve, String note, Map<String, Object> edits,
                                                 UserPrincipal p) {
        requireSupervisor(p);
        ConsultationRecord r = consultations.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found: " + id));
        if (!isAdmin(p) && !Objects.equals(r.getSalonId(), p.getSalonId())) {
            throw new AccessDeniedException("This consultation belongs to another salon");
        }
        if (Objects.equals(r.getSupervisionRequestedBy(), p.getUserId())) {
            throw new AccessDeniedException("You can't approve your own consultation");
        }
        if (!"REQUESTED".equals(r.getSupervisionStatus())) {
            throw new ConsultationLockedException("There is no open approval request for this consultation");
        }
        if (!approve && (note == null || note.isBlank())) {
            throw new IllegalArgumentException("Please say what the student should change");
        }
        if (approve && edits != null && !edits.isEmpty()) {
            if (edits.get("id") != null && !id.equals(str(edits.get("id")))) {
                throw new IllegalArgumentException("Consultation id in the edits does not match the URL");
            }
            Map<String, Object> stored = readJson(r.getPayload());
            if (stored == null) stored = new LinkedHashMap<>();
            List<String> changed = new ArrayList<>();
            for (String k : REVIEWED_FIELDS) {
                if (edits.containsKey(k) && !sameValue(edits.get(k), stored.get(k))) {
                    stored.put(k, edits.get(k));
                    changed.add(k);
                }
            }
            if (!changed.isEmpty()) {
                stored.put("supervisorEdited", changed);
                r.setPayload(json.writeValueAsString(stored));
            }
        }
        r.setSupervisionStatus(approve ? "APPROVED" : "REJECTED");
        r.setSupervisorUserId(p.getUserId());
        r.setSupervisorName(p.getFullName());
        r.setSupervisionDecidedAt(LocalDateTime.now());
        r.setSupervisionNote(truncate(note != null ? note.trim() : null, 300));
        consultations.save(r);
        if (notifier != null && r.getSupervisionRequestedBy() != null) {
            notifier.inbox(r.getSupervisionRequestedBy(), "CONSULTATION",
                    approve ? "Consultation approved" : "Consultation needs changes",
                    approve ? p.getFullName() + " approved your consultation. The client can see it now."
                            : p.getFullName() + " asked for changes: " + note.trim(), "consultations");
        }
        return supervisionOf(r);
    }

    /** People whose role may approve student consultations; stylists also need a verified licence. Admins always. */
    private void requireSupervisor(UserPrincipal p) {
        requireUser(p);
        if (isAdmin(p)) return;
        if (!com.vela.security.AccessRules.can(p, com.vela.roles.Permission.CONSULT_APPROVE)) {
            throw new AccessDeniedException("Your role doesn't allow approving student consultations");
        }
        if (hasRole(p, Role.ROLE_MANAGER)) return;
        if (isSupervised(p)) {
            throw new AccessDeniedException("Your own consultations need approval, so you can't approve others' yet");
        }
        if (hasRole(p, Role.ROLE_STYLIST)
                && StylistLicenseController.isLicensedProfessional(users.findById(p.getUserId()).orElse(null))) return;
        if (hasRole(p, Role.ROLE_STYLIST)) throw StylistLicenseController.notLicensed();
        throw new AccessDeniedException("Only a licensed stylist or the salon manager can supervise students");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean studentMayRunAi(String id, Long studentUserId) {
        return id != null && consultations.findById(id)
                .filter(r -> Objects.equals(r.getCreatedByUserId(), studentUserId))
                .map(r -> !"REQUESTED".equals(r.getSupervisionStatus()) && !"APPROVED".equals(r.getSupervisionStatus()))
                .orElse(false);
    }

    /** A student may start only so many consultations per day (salon time); the manager sets the number. */
    private void requireUnderStudentDailyLimit(UserPrincipal p, Long salonId) {
        Long salon = salonId != null ? salonId : p.getSalonId();
        int limit = catalog != null ? catalog.studentDailyLimit(salon)
                : com.vela.catalog.SalonSchedule.DEFAULT_STUDENT_DAILY_LIMIT;
        String tz = null;
        if (salon != null && salonRepository != null) {
            tz = salonRepository.findById(salon).map(com.vela.entity.Salon::getTimeZone).orElse(null);
        }
        java.time.ZoneId zone = java.time.ZoneId.of(com.vela.config.UsTimeZones.orDefault(tz));
        LocalDateTime dayStart = java.time.LocalDate.now(zone).atStartOfDay(zone)
                .withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
        long today = consultations.countByCreatedByUserIdAndCreatedAtGreaterThanEqual(p.getUserId(), dayStart);
        if (today >= limit) {
            throw new IllegalArgumentException(limit == 0
                    ? "Your salon is not taking student consultations right now. Ask your manager."
                    : "You have reached today's limit of " + limit + " consultation" + (limit == 1 ? "" : "s")
                      + ". Your manager can change this limit.");
        }
    }

    /** True when the caller may run AI / sign for this consultation (students need approval). */
    @Override
    @Transactional(readOnly = true)
    public boolean isApprovedForStudent(String id) {
        return id != null && consultations.findById(id)
                .map(r -> "APPROVED".equals(r.getSupervisionStatus())).orElse(false);
    }

    private Map<String, Object> supervisionOf(ConsultationRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> c = Optional.ofNullable(readJson(r.getPayload())).orElse(Map.of());
        m.put("id", r.getId());
        m.put("status", r.getSupervisionStatus() != null ? r.getSupervisionStatus() : "NOT_REQUESTED");
        m.put("clientName", c.get("clientName"));
        m.put("service", c.get("service"));
        m.put("agreedFormula", c.get("agreedFormula"));
        m.put("requestedByName", r.getSupervisionRequestedByName());
        m.put("requestedAt", r.getSupervisionRequestedAt());
        m.put("supervisorName", r.getSupervisorName());
        m.put("decidedAt", r.getSupervisionDecidedAt());
        m.put("note", r.getSupervisionNote());
        m.put("consultation", readJson(r.getPayload()));
        return m;
    }

    private static void validatePng(String base64, String label) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(label + " is not valid base64");
        }
        boolean png = bytes.length > 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
        if (!png) throw new IllegalArgumentException(label + " must be a PNG image");
        if (bytes.length > MAX_SIGNATURE_BYTES) throw new IllegalArgumentException(label + " is too large");
    }

    /**
     * Same meaning for a supervisor's edit: 85 equals 85.0, and missing / "" / an object whose
     * values are all empty are all "nothing".
     */
    private boolean sameValue(Object a, Object b) {
        Object x = normalized(a);
        Object y = normalized(b);
        if (x == null || y == null) return x == y;
        return canonical(x).equals(canonical(y));
    }

    private static Object normalized(Object v) {
        if (v == null) return null;
        if (v instanceof String s) return s.isBlank() ? null : s.trim();
        if (v instanceof Number n) return new java.math.BigDecimal(n.toString()).stripTrailingZeros().toPlainString();
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new TreeMap<>();
            m.forEach((k, val) -> {
                Object nv = normalized(val);
                if (nv != null) out.put(String.valueOf(k), nv);
            });
            return out.isEmpty() ? null : out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = l.stream().map(ConsultationServiceImpl::normalized).toList();
            return out.isEmpty() ? null : out;
        }
        return v;
    }

    /** JSON with map keys sorted at every level, so equal content always gives the same string. */
    @SuppressWarnings("unchecked")
    private String canonical(Object value) {
        return json.writeValueAsString(sortKeys(value));
    }

    @SuppressWarnings("unchecked")
    private static Object sortKeys(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> sorted = new TreeMap<>();
            m.forEach((k, val) -> sorted.put(String.valueOf(k), sortKeys(val)));
            return sorted;
        }
        if (v instanceof List<?> l) return l.stream().map(ConsultationServiceImpl::sortKeys).toList();
        return v;
    }

    private static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The services of a consultation: the names in "services" (several in one visit, like cut + colour + blow-dry),
     * or the single "service" from consultations made before that.
     */
    public static List<String> serviceNames(Map<String, Object> caseJson) {
        List<String> out = new ArrayList<>();
        Object list = caseJson == null ? null : caseJson.get("services");
        if (list instanceof List<?> l) {
            for (Object o : l) {
                Object name = o instanceof Map<?, ?> m ? m.get("name") : o;
                if (name != null && !String.valueOf(name).isBlank()) out.add(String.valueOf(name).trim());
            }
        }
        if (out.isEmpty() && caseJson != null && caseJson.get("service") != null && !String.valueOf(caseJson.get("service")).isBlank()) {
            out.add(String.valueOf(caseJson.get("service")).trim());
        }
        return out;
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
        if (!com.vela.security.AccessRules.can(p, com.vela.roles.Permission.SALON_SETTINGS)) {
            throw new AccessDeniedException("Your role doesn't allow changing the chairs");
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
