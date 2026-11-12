package com.vela.features;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** The color and product lines a salon or school carries. Staff read them; the manager or an admin edits. */
@RestController
@RequestMapping("/api/v1/product-lines")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class ProductLineController {

    private final ProductLineService lines;

    public record SaveRequest(List<Map<String, Object>> lines) {
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> get(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(lines.get(salonId), "Product lines"));
    }

    @PutMapping("/{salonId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> save(@PathVariable("salonId") Long salonId, @RequestBody SaveRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(lines.save(salonId, r.lines()), "Product lines saved"));
    }
}
