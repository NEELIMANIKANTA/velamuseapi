package com.vela.home;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** The style gallery (public reading, admin/manager editing) and clients' inspiration boards. */
@RestController
@RequiredArgsConstructor
public class StyleController {

    private final StyleGalleryService gallery;
    private final InspirationService inspiration;

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String msg) {
        return ResponseEntity.ok(ApiResponse.ok(data, msg));
    }

    // ---------------------------------------------------------------- style gallery

    @GetMapping("/api/v1/public/styles")
    public ResponseEntity<ApiResponse<Map<String, Object>>> styles(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                  @RequestParam(value = "category", required = false) String category,
                                                                  @RequestParam(value = "audience", required = false) String audience,
                                                                  @RequestParam(value = "q", required = false) String q) {
        return ok(gallery.publicGallery(salonId, category, audience, q), "Style gallery");
    }

    @GetMapping("/api/v1/styles/manage")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> manage(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(gallery.manage(salonId), "Style gallery");
    }

    @PostMapping("/api/v1/styles")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestBody StyleGalleryService.LookInput in) {
        return ok(gallery.save(null, in), "Look added");
    }

    @PutMapping("/api/v1/styles/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@PathVariable("id") Long id, @RequestBody StyleGalleryService.LookInput in) {
        return ok(gallery.save(id, in), "Look saved");
    }

    @DeleteMapping("/api/v1/styles/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_CONTENT_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> delete(@PathVariable("id") Long id) {
        return ok(gallery.delete(id), "Look removed");
    }

    // ---------------------------------------------------------------- the client's inspiration board

    @GetMapping("/api/v1/me/inspiration")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        return ok(inspiration.mine(), "Your inspiration");
    }

    @PostMapping(value = "/api/v1/me/inspiration/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addPhoto(@RequestParam("file") MultipartFile file,
                                                                    @RequestParam(value = "note", required = false) String note) throws IOException {
        return ok(inspiration.addPhoto(file, note), "Photo added");
    }

    @PostMapping("/api/v1/me/inspiration/looks")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addLook(@RequestBody InspirationService.LookPick in) {
        return ok(inspiration.addLook(in), "Look saved");
    }

    @DeleteMapping("/api/v1/me/inspiration/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> remove(@PathVariable("id") Long id) {
        return ok(inspiration.remove(id), "Removed");
    }

    /** Staff: the client's board during a consultation (by the client's email). */
    @GetMapping("/api/v1/inspiration/client")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> forClient(@RequestParam("email") String email) {
        return ok(inspiration.forClient(email), "Client inspiration");
    }

    /** A client photo for a signed, short-lived link (images can't send a sign-in header). */
    @GetMapping("/api/v1/public/inspiration/{id}")
    public ResponseEntity<byte[]> photo(@PathVariable("id") Long id, @RequestParam("exp") Long exp, @RequestParam("sig") String sig) throws IOException {
        InspirationService.PhotoFile f = inspiration.photo(id, exp, sig);
        if (f == null) return ResponseEntity.status(403).build();
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(30)).cachePrivate())
                .contentType(MediaType.parseMediaType(f.contentType())).body(f.bytes());
    }
}
