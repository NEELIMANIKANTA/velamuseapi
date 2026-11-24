package com.vela.service.impl;

import com.vela.entity.Salon;
import com.vela.model.request.SalonCreateRequest;
import com.vela.model.request.SalonUpdateRequest;
import com.vela.model.response.SalonResponse;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.service.SalonService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SalonServiceImpl implements SalonService {

    private final SalonRepository salonRepository;
    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public List<SalonResponse> getSalons(String search, String salonType, Boolean active) {
        List<Salon> salons;

        if (search != null && !search.trim().isEmpty()) {
            salons = salonRepository.searchSalons(search.trim());
        } else if (active != null) {
            salons = salonRepository.findByActive(active);
        } else {
            salons = salonRepository.findAll();
        }

        // Apply in-memory type filter if specified
        if (salonType != null && !salonType.trim().isEmpty() && !salonType.equalsIgnoreCase("ALL")) {
            salons = salons.stream()
                    .filter(s -> s.getSalonType() != null && s.getSalonType().equalsIgnoreCase(salonType.trim()))
                    .collect(Collectors.toList());
        }

        return salons.stream()
                .map(s -> {
                    long members = userRepository.findAll().stream()
                            .filter(u -> u.getSalon() != null && s.getSalonId().equals(u.getSalon().getSalonId()))
                            .count();
                    return SalonResponse.fromEntity(s, members);
                })
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public SalonResponse getSalonById(Long salonId) {
        Salon salon = salonRepository.findById(salonId)
                .orElseThrow(() -> new IllegalArgumentException("Studio branch not found with ID: " + salonId));

        long members = userRepository.findAll().stream()
                .filter(u -> u.getSalon() != null && salon.getSalonId().equals(u.getSalon().getSalonId()))
                .count();

        return SalonResponse.fromEntity(salon, members);
    }

    @Override
    @Transactional
    public SalonResponse createSalon(SalonCreateRequest request) {
        log.info("Creating new studio branch: name={}, type={}", request.getName(), request.getSalonType());

        Salon salon = Salon.builder()
                .name(request.getName().trim())
                .salonType(request.getSalonType() != null ? request.getSalonType().toUpperCase().trim() : "SALON")
                .address(request.getAddress() != null ? request.getAddress().trim() : null)
                .phone(request.getPhone() != null ? request.getPhone().trim() : null)
                .imageUrl(studioPhoto(request.getImageUrl()))
                .latitude(request.getLatitude())
                .longitude(request.getLongitude())
                .timeZone(com.vela.config.UsTimeZones.validate(request.getTimeZone()))
                .active(request.getActive() != null ? request.getActive() : true)
                .build();

        Salon saved = salonRepository.save(salon);
        return SalonResponse.fromEntity(saved, 0);
    }

    @Override
    @Transactional
    public SalonResponse updateSalon(Long salonId, SalonUpdateRequest request) {
        log.info("Updating studio branch ID {}: name={}", salonId, request.getName());

        Salon salon = salonRepository.findById(salonId)
                .orElseThrow(() -> new IllegalArgumentException("Studio branch not found with ID: " + salonId));

        if (request.getName() != null && !request.getName().trim().isEmpty()) {
            salon.setName(request.getName().trim());
        }
        if (request.getSalonType() != null && !request.getSalonType().trim().isEmpty()) {
            salon.setSalonType(request.getSalonType().toUpperCase().trim());
        }
        if (request.getAddress() != null) {
            salon.setAddress(request.getAddress().trim());
        }
        if (request.getPhone() != null) {
            salon.setPhone(request.getPhone().trim());
        }
        if (request.getImageUrl() != null) {
            salon.setImageUrl(studioPhoto(request.getImageUrl()));
        }
        if (request.getLatitude() != null) {
            salon.setLatitude(request.getLatitude());
        }
        if (request.getLongitude() != null) {
            salon.setLongitude(request.getLongitude());
        }
        if (request.getActive() != null) {
            salon.setActive(request.getActive());
        }
        if (request.getTimeZone() != null && !request.getTimeZone().isBlank()) {
            salon.setTimeZone(com.vela.config.UsTimeZones.validate(request.getTimeZone()));
        }

        Salon updated = salonRepository.save(salon);
        long members = userRepository.findAll().stream()
                .filter(u -> u.getSalon() != null && updated.getSalonId().equals(u.getSalon().getSalonId()))
                .count();

        return SalonResponse.fromEntity(updated, members);
    }

    @Override
    @Transactional
    public SalonResponse toggleSalonStatus(Long salonId) {
        Salon salon = salonRepository.findById(salonId)
                .orElseThrow(() -> new IllegalArgumentException("Studio branch not found with ID: " + salonId));

        salon.setActive(!salon.isActive());
        Salon saved = salonRepository.save(salon);

        long members = userRepository.findAll().stream()
                .filter(u -> u.getSalon() != null && saved.getSalonId().equals(u.getSalon().getSalonId()))
                .count();

        return SalonResponse.fromEntity(saved, members);
    }

    @Override
    @Transactional
    public void deleteSalon(Long salonId) {
        log.info("Deleting studio branch ID: {}", salonId);
        Salon salon = salonRepository.findById(salonId)
                .orElseThrow(() -> new IllegalArgumentException("Studio branch not found with ID: " + salonId));

        salonRepository.delete(salon);
    }

    /** A studio photo link: an uploaded photo ("/catalog/images/{id}") or an https link; blank removes it. */
    static String studioPhoto(String url) {
        if (url == null || url.isBlank()) return null;
        String u = url.trim();
        if (u.length() > 500) throw new IllegalArgumentException("The photo link is too long");
        if (u.matches("^/catalog/images/[0-9a-fA-F-]{36}$") || u.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) return u;
        throw new IllegalArgumentException("Upload the studio photo again");
    }
}
