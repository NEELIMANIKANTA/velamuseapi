package com.vela.home;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Home carousel slides and packages: public reading, management by admins and salon managers, buying and using packages. */
@RestController
@RequiredArgsConstructor
public class HomeController {

    private final HomeContentService home;
    private final PackagePurchaseService purchases;

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String msg) {
        return ResponseEntity.ok(ApiResponse.ok(data, msg));
    }

    // ---------------------------------------------------------------- everyone (no sign-in needed)

    @GetMapping("/api/v1/public/home")
    public ResponseEntity<ApiResponse<Map<String, Object>>> publicHome(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(home.publicHome(salonId), "Home");
    }

    @GetMapping("/api/v1/public/packages/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> publicPackage(@PathVariable("id") Long id) {
        return ok(home.publicPackage(id), "Package");
    }

    // ---------------------------------------------------------------- admins and salon managers

    @GetMapping("/api/v1/home/banners")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> banners(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(home.manageBanners(salonId), "Slides");
    }

    @PostMapping("/api/v1/home/banners")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createBanner(@RequestBody HomeContentService.BannerInput in) {
        return ok(home.saveBanner(null, in), "Slide added");
    }

    @PutMapping("/api/v1/home/banners/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateBanner(@PathVariable("id") Long id, @RequestBody HomeContentService.BannerInput in) {
        return ok(home.saveBanner(id, in), "Slide saved");
    }

    @DeleteMapping("/api/v1/home/banners/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deleteBanner(@PathVariable("id") Long id) {
        return ok(home.deleteBanner(id), "Slide removed");
    }

    @GetMapping("/api/v1/packages/manage")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> managePackages(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(home.managePackages(salonId), "Packages");
    }

    @PostMapping("/api/v1/packages")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createPackage(@RequestBody HomeContentService.PackageInput in) {
        return ok(home.savePackage(null, in), "Package added");
    }

    @PutMapping("/api/v1/packages/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updatePackage(@PathVariable("id") Long id, @RequestBody HomeContentService.PackageInput in) {
        return ok(home.savePackage(id, in), "Package saved");
    }

    @DeleteMapping("/api/v1/packages/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deletePackage(@PathVariable("id") Long id) {
        return ok(home.deletePackage(id), "Package removed");
    }

    @PostMapping("/api/v1/packages/{id}/grant")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> grant(@PathVariable("id") Long id, @RequestBody PackagePurchaseService.GrantInput in) {
        return ok(purchases.grant(id, in), "Package given");
    }

    @GetMapping("/api/v1/packages/{id}/holders")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> holders(@PathVariable("id") Long id) {
        return ok(purchases.holders(id), "Package holders");
    }

    // ---------------------------------------------------------------- clients

    @PostMapping("/api/v1/packages/{id}/buy")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> buy(@PathVariable("id") Long id) {
        return ok(purchases.buy(id), "Checkout started");
    }

    @GetMapping("/api/v1/packages/mine")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        return ok(purchases.mine(), "Your packages");
    }
}
