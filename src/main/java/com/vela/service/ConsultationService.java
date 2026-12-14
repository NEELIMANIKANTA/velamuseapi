package com.vela.service;

import com.vela.model.request.ConsultationAmendRequest;
import com.vela.model.request.ConsultationSignRequest;
import com.vela.security.UserPrincipal;

import java.util.List;
import java.util.Map;

/**
 * Stores consultation cases and the live chair board. Cases and chairs are kept as the
 * app's own JSON, so the app's models stay the single source of truth for their shape.
 */
public interface ConsultationService {

    Map<String, Object> saveConsultation(Map<String, Object> caseJson, UserPrincipal principal);

    /** Client + professional e-sign the plan; afterwards the plan is locked. */
    Map<String, Object> signConsultation(String id, ConsultationSignRequest request, UserPrincipal principal,
                                         String ip, String device);

    /** Signature record (who, when, consent, signature images, fingerprint). */
    Map<String, Object> getSignature(String id, UserPrincipal principal);

    /** Correction to a signed consultation, kept alongside the original. */
    List<Map<String, Object>> addAmendment(String id, ConsultationAmendRequest request, UserPrincipal principal);

    List<Map<String, Object>> listAmendments(String id, UserPrincipal principal);

    /** Student asks a licensed stylist / manager to approve the plan before AI and signing. */
    Map<String, Object> requestSupervision(String id, Map<String, Object> caseJson, UserPrincipal principal);

    Map<String, Object> getSupervision(String id, UserPrincipal principal);

    /** Open requests in the supervisor's salon (all salons for admins). */
    List<Map<String, Object>> pendingSupervision(UserPrincipal principal);

    Map<String, Object> decideSupervision(String id, boolean approve, String note, UserPrincipal principal);

    /** Approve or send back; on approve the supervisor may also correct the results (edits). */
    Map<String, Object> decideSupervision(String id, boolean approve, String note, Map<String, Object> edits,
                                          UserPrincipal principal);

    /** Students run the AI on their own saved draft, until they send it for approval. */
    boolean studentMayRunAi(String consultationId, Long studentUserId);

    /** Students, and stylists whose manager turned on "needs approval": consultations are approved before signing. */
    boolean isSupervised(UserPrincipal p);

    boolean isApprovedForStudent(String consultationId);

    List<Map<String, Object>> listConsultations(Long salonId, String clientEmail, UserPrincipal principal);

    List<Map<String, Object>> getChairStations(Long salonId, UserPrincipal principal);

    Map<String, Object> saveChairStation(int chairNumber, Long salonId, Map<String, Object> stationJson,
                                         UserPrincipal principal);

    int getChairCount(Long salonId, UserPrincipal principal);

    int setChairCount(Long salonId, int count, UserPrincipal principal);
}
