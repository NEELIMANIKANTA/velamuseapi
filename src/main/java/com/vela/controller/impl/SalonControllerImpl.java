package com.vela.controller.impl;

import com.vela.controller.SalonController;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.model.request.SalonCreateRequest;
import com.vela.model.request.SalonUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.SalonResponse;
import com.vela.service.AuditLogService;
import com.vela.service.SalonService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
public class SalonControllerImpl implements SalonController {

    private final SalonService salonService;
    private final AuditLogService auditLogService;
    private final com.vela.security.AccessRules accessRules;

    @Override
    public ResponseEntity<ApiResponse<List<SalonResponse>>> getSalons(String search, String type, Boolean active) {
        List<SalonResponse> salons = salonService.getSalons(search, type, active);
        return ResponseEntity.ok(ApiResponse.ok(salons, "Studio branches retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<SalonResponse>> getSalonById(Long salonId) {
        SalonResponse salon = salonService.getSalonById(salonId);
        return ResponseEntity.ok(ApiResponse.ok(salon, "Studio branch retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<SalonResponse>> createSalon(SalonCreateRequest request) {
        SalonResponse created = salonService.createSalon(request);
        try {
            auditLogService.log(
                    AuditOperationType.CREATE,
                    AuditCategory.STUDIO_MANAGEMENT,
                    "STUDIO_BRANCH_CREATED",
                    "Created new studio branch: " + created.getName() + " (" + created.getSalonType() + ")",
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "Salon",
                    created.getSalonId() != null ? created.getSalonId().toString() : null,
                    created.getName(),
                    null,
                    "Address: " + created.getAddress() + ", Phone: " + created.getPhone(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(created, "Studio branch created successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<SalonResponse>> updateSalon(Long salonId, SalonUpdateRequest request) {
        accessRules.requireSalonAccess(salonId); // managers: their own salon only
        SalonResponse updated = salonService.updateSalon(salonId, request);
        try {
            auditLogService.log(
                    AuditOperationType.UPDATE,
                    AuditCategory.STUDIO_MANAGEMENT,
                    "STUDIO_BRANCH_UPDATED",
                    "Updated studio branch details: " + updated.getName() + " (ID #" + salonId + ")",
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "Salon",
                    salonId != null ? salonId.toString() : null,
                    updated.getName(),
                    null,
                    "Updated address: " + updated.getAddress() + ", phone: " + updated.getPhone(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(updated, "Studio branch updated successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<SalonResponse>> toggleStatus(Long salonId) {
        SalonResponse updated = salonService.toggleSalonStatus(salonId);
        try {
            String statusStr = updated.isActive() ? "ACTIVE" : "INACTIVE";
            auditLogService.log(
                    updated.isActive() ? AuditOperationType.UPDATE : AuditOperationType.DELETE,
                    AuditCategory.STUDIO_MANAGEMENT,
                    "STUDIO_STATUS_TOGGLED",
                    "Studio branch ID #" + salonId + " (" + updated.getName() + ") toggled to " + statusStr,
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "Salon",
                    salonId != null ? salonId.toString() : null,
                    updated.getName(),
                    null,
                    "Active status is now: " + updated.isActive(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(updated, "Studio branch status updated"));
    }

    @Override
    public ResponseEntity<ApiResponse<String>> deleteSalon(Long salonId) {
        salonService.deleteSalon(salonId);
        try {
            auditLogService.log(
                    AuditOperationType.DELETE,
                    AuditCategory.STUDIO_MANAGEMENT,
                    "STUDIO_BRANCH_DELETED",
                    "Deleted studio branch ID #" + salonId,
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "Salon",
                    salonId != null ? salonId.toString() : null,
                    null,
                    null,
                    "Studio branch record deleted from database.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok("Studio branch deleted", "Studio branch deleted successfully"));
    }
}
