package com.vela.service;

import com.vela.security.UserPrincipal;

import java.util.List;
import java.util.Map;

/**
 * Stores consultation cases and the live chair board. Cases and chairs are kept as the
 * app's own JSON, so the app's models stay the single source of truth for their shape.
 */
public interface ConsultationService {

    Map<String, Object> saveConsultation(Map<String, Object> caseJson, UserPrincipal principal);

    List<Map<String, Object>> listConsultations(Long salonId, String clientEmail, UserPrincipal principal);

    List<Map<String, Object>> getChairStations(Long salonId, UserPrincipal principal);

    Map<String, Object> saveChairStation(int chairNumber, Long salonId, Map<String, Object> stationJson,
                                         UserPrincipal principal);

    int getChairCount(Long salonId, UserPrincipal principal);

    int setChairCount(Long salonId, int count, UserPrincipal principal);
}
