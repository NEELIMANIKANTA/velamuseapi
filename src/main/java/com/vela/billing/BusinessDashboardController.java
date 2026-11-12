package com.vela.billing;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/** The admin's business dashboard (revenue, studio payments, growth). */
@RestController
@RequestMapping("/api/v1/admin/business")
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
@RequiredArgsConstructor
public class BusinessDashboardController {

    private final BusinessDashboardService dashboard;

    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> get(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(dashboard.dashboard(from, to, salonId), "Business dashboard"));
    }
}
