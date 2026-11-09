package com.vela.catalog;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * What anyone may see without signing in (website and the app's guest browsing):
 * salons, the service menu with prices and ratings, and categories. Booking still needs an account.
 */
@RestController
@RequestMapping("/api/v1/public/catalog")
@RequiredArgsConstructor
public class PublicCatalogController {

    private final CatalogService catalog;

    @GetMapping("/salons")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salons(
            @RequestParam(name = "lat", required = false) Double lat,
            @RequestParam(name = "lng", required = false) Double lng) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(2)))
                .body(ApiResponse.ok(catalog.publicSalons(lat, lng), "Salons"));
    }

    @GetMapping("/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> services(
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(2)))
                .body(ApiResponse.ok(catalog.publicServices(salonId), "Services"));
    }

    @GetMapping("/categories")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> categories() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)))
                .body(ApiResponse.ok(catalog.publicCategories(), "Categories"));
    }
}
