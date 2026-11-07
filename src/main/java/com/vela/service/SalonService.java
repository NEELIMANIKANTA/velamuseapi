package com.vela.service;

import com.vela.model.request.SalonCreateRequest;
import com.vela.model.request.SalonUpdateRequest;
import com.vela.model.response.SalonResponse;

import java.util.List;

public interface SalonService {

    List<SalonResponse> getSalons(String search, String salonType, Boolean active);

    SalonResponse getSalonById(Long salonId);

    SalonResponse createSalon(SalonCreateRequest request);

    SalonResponse updateSalon(Long salonId, SalonUpdateRequest request);

    SalonResponse toggleSalonStatus(Long salonId);

    void deleteSalon(Long salonId);
}
