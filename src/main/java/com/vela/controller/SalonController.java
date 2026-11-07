package com.vela.controller;

import com.vela.model.request.SalonCreateRequest;
import com.vela.model.request.SalonUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.SalonResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RequestMapping("/api/v1/salons")
public interface SalonController {

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<List<SalonResponse>>> getSalons(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "active", required = false) Boolean active
    );

    @GetMapping("/{salonId}")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<SalonResponse>> getSalonById(@PathVariable("salonId") Long salonId);

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<SalonResponse>> createSalon(@Valid @RequestBody SalonCreateRequest request);

    @PutMapping("/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<SalonResponse>> updateSalon(
            @PathVariable("salonId") Long salonId,
            @Valid @RequestBody SalonUpdateRequest request
    );

    @PatchMapping("/{salonId}/toggle-status")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<SalonResponse>> toggleStatus(@PathVariable("salonId") Long salonId);

    @DeleteMapping("/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasRole('ADMIN')")
    ResponseEntity<ApiResponse<String>> deleteSalon(@PathVariable("salonId") Long salonId);
}
