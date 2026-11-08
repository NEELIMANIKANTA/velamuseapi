package com.vela.catalog;

import com.vela.academy.VideoStore;
import com.vela.entity.Role;
import com.vela.model.response.ApiResponse;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Service photos. Staff upload (max 5 MB, JPEG/PNG/WebP); anyone can view them, because
 * the service menu is shown to clients (and on the web portal) like any salon website.
 */
@RestController
@RequestMapping("/api/v1/catalog/images")
@RequiredArgsConstructor
public class CatalogImageController {

    static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final CatalogImageRepository images;
    private final VideoStore store;
    private final AccessRules access;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> upload(@RequestParam("file") MultipartFile file) throws IOException {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p) && !AccessRules.has(p, Role.ROLE_MANAGER) && !AccessRules.has(p, Role.ROLE_STYLIST)) {
            throw new AccessDeniedException("Only salon staff can upload service photos");
        }
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a photo");
        if (file.getSize() > MAX_BYTES) throw new IllegalArgumentException("Photos can be at most 5 MB");
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (type.equals("image/jpg")) type = "image/jpeg";
        if (!TYPES.contains(type)) throw new IllegalArgumentException("Use a JPEG, PNG or WebP photo");
        String id = UUID.randomUUID().toString();
        String key = "catalog/" + id;
        try (InputStream in = file.getInputStream()) {
            store.put(key, in, file.getSize(), type);
        }
        images.save(CatalogImage.builder().id(id).storageKey(key).contentType(type)
                .sizeBytes(file.getSize()).uploadedBy(p.getUserId()).build());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("url", "/catalog/images/" + id); // relative to /api/v1, works on any server address
        m.put("sizeBytes", file.getSize());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(m, "Photo uploaded"));
    }

    /** Public: the photo itself (open in SecurityConfig). Cached by phones and browsers for a day. */
    @GetMapping("/{id}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<byte[]> view(@PathVariable("id") String id) throws IOException {
        CatalogImage img = images.findById(id).orElse(null);
        if (img == null) return ResponseEntity.notFound().build();
        byte[] bytes;
        try (InputStream in = store.open(img.getStorageKey(), 0, img.getSizeBytes() - 1)) {
            bytes = in.readAllBytes();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(img.getContentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .body(bytes);
    }
}
