package com.vela.pro;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Professional profiles, specialties, client search and portfolios. */
@RestController
@RequiredArgsConstructor
public class ProController {

    private final ProService pros;
    private final PortfolioService portfolio;

    // ---- my profile

    @GetMapping("/api/v1/pro/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me() {
        return ResponseEntity.ok(ApiResponse.ok(pros.me(), "My profile"));
    }

    @PutMapping("/api/v1/pro/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveMe(@RequestBody ProService.ProfileInput in) {
        return ResponseEntity.ok(ApiResponse.ok(pros.saveMe(in), "Profile saved"));
    }

    public record ShareInput(Boolean on) {
    }

    @PostMapping("/api/v1/pro/me/share")
    public ResponseEntity<ApiResponse<Map<String, Object>>> share(@RequestBody ShareInput in) {
        boolean on = in == null || !Boolean.FALSE.equals(in.on());
        return ResponseEntity.ok(ApiResponse.ok(pros.share(on), on ? "Share link ready" : "Sharing turned off"));
    }

    // ---- client search

    @GetMapping("/api/v1/pros/specialties")
    public ResponseEntity<ApiResponse<List<String>>> specialties() {
        return ResponseEntity.ok(ApiResponse.ok(pros.specialties(), "Specialties"));
    }

    @GetMapping("/api/v1/pros")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> search(
            @RequestParam(name = "specialty", required = false) String specialty,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "lat", required = false) Double lat,
            @RequestParam(name = "lng", required = false) Double lng) {
        return ResponseEntity.ok(ApiResponse.ok(pros.search(specialty, q, lat, lng), "Professionals"));
    }

    @GetMapping("/api/v1/pros/{userId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> pro(@PathVariable("userId") Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(pros.pro(userId), "Professional"));
    }

    // ---- portfolio

    @PostMapping(value = "/api/v1/portfolio/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> upload(@RequestPart("file") MultipartFile file) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(portfolio.upload(file), "Uploaded"));
    }

    @GetMapping("/api/v1/portfolio/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mine() {
        return ResponseEntity.ok(ApiResponse.ok(portfolio.mine(), "My portfolio"));
    }

    @GetMapping("/api/v1/portfolio/users/{userId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ofUser(@PathVariable("userId") Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(portfolio.ofUser(userId), "Portfolio"));
    }

    @PostMapping("/api/v1/portfolio")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestBody PortfolioService.ItemInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(portfolio.create(in), "Added to your portfolio"));
    }

    @PutMapping("/api/v1/portfolio/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@PathVariable("id") Long id, @RequestBody PortfolioService.ItemInput in) {
        return ResponseEntity.ok(ApiResponse.ok(portfolio.update(id, in), "Saved"));
    }

    @DeleteMapping("/api/v1/portfolio/{id}")
    public ResponseEntity<ApiResponse<String>> delete(@PathVariable("id") Long id) {
        portfolio.delete(id);
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Removed from your portfolio"));
    }

    @PostMapping("/api/v1/portfolio/from-practice/{practiceId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> fromPractice(@PathVariable("practiceId") Long practiceId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(portfolio.fromPractice(practiceId), "Added to your portfolio"));
    }

    // ---- the client's photo permissions

    @GetMapping("/api/v1/portfolio/consents")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> consents() {
        return ResponseEntity.ok(ApiResponse.ok(portfolio.myConsents(), "Photo requests"));
    }

    public record AnswerInput(Boolean allow) {
    }

    @PostMapping("/api/v1/portfolio/consents/{itemId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> answer(@PathVariable("itemId") Long itemId, @RequestBody AnswerInput in) {
        boolean allow = in != null && Boolean.TRUE.equals(in.allow());
        return ResponseEntity.ok(ApiResponse.ok(portfolio.answer(itemId, allow), allow ? "Thanks, permission given" : "Saved. It stays private."));
    }

    // ---- the public share page (no sign-in)

    @GetMapping("/api/v1/public/portfolio/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> shared(@PathVariable("token") String token) {
        try {
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(ApiResponse.ok(pros.shared(token), "Portfolio"));
        } catch (ProService.PortfolioGoneException e) {
            return ResponseEntity.status(HttpStatus.GONE).header("Cache-Control", "no-store").body(ApiResponse.error(e.getMessage()));
        }
    }
}
