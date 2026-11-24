package com.vela.notify;

import com.vela.model.response.ApiResponse;
import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The signed-in person's inbox. */
@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class NotificationController {

    private final Notifier notifier;
    private final AccessRules access;
    private final AdminMessageService adminMessages;

    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> list() {
        return ResponseEntity.ok(ApiResponse.ok(notifier.list(access.current().getUserId()), "Notifications"));
    }

    @GetMapping("/unread-count")
    public ResponseEntity<ApiResponse<Map<String, Object>>> unread() {
        return ResponseEntity.ok(ApiResponse.ok(Map.of("unread", notifier.unread(access.current().getUserId())), "Unread"));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<ApiResponse<String>> read(@PathVariable("id") Long id) {
        notifier.markRead(access.current().getUserId(), id);
        return ResponseEntity.ok(ApiResponse.ok("ok", "Marked as read"));
    }

    public record PushTokenRequest(String token, String platform) {}

    /** The app registers its Firebase token after sign-in (and when Firebase rotates it). */
    @PostMapping("/push-token")
    public ResponseEntity<ApiResponse<String>> registerPhone(@RequestBody PushTokenRequest r) {
        notifier.registerPhone(access.current().getUserId(), r.token(), r.platform());
        return ResponseEntity.ok(ApiResponse.ok("ok", "Notifications on for this phone"));
    }

    /** Sign-out: stop notifications to this phone. */
    @PostMapping("/push-token/remove")
    public ResponseEntity<ApiResponse<String>> unregisterPhone(@RequestBody PushTokenRequest r) {
        notifier.unregisterPhone(access.current().getUserId(), r.token());
        return ResponseEntity.ok(ApiResponse.ok("ok", "Notifications off for this phone"));
    }

    /** Admin: how many people (and phones) a message would reach. */
    @GetMapping("/admin-message/audience")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> audience(@RequestParam(value = "audience", required = false) String audience,
                                                                     @RequestParam(value = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(adminMessages.count(audience, salonId), "Audience"));
    }

    /** Admin: send a message (with an optional picture) to everyone, clients or staff. */
    @PostMapping("/admin-message")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> adminMessage(@RequestBody AdminMessageService.Request r) {
        return ResponseEntity.ok(ApiResponse.ok(adminMessages.send(r, access.current().getUserId()), "Message sent"));
    }

    @PostMapping("/read-all")
    public ResponseEntity<ApiResponse<String>> readAll() {
        notifier.markAllRead(access.current().getUserId());
        return ResponseEntity.ok(ApiResponse.ok("ok", "All marked as read"));
    }
}
