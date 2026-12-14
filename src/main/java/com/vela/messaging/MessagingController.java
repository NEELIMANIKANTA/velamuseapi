package com.vela.messaging;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** A business's announcements and scheduled reminders. */
@RestController
@RequestMapping("/api/v1/messages")
@RequiredArgsConstructor
public class MessagingController {

    private final MessagingService messaging;

    @GetMapping
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> list() {
        return ResponseEntity.ok(ApiResponse.ok(messaging.list(), "Messages"));
    }

    @GetMapping("/options")
    public ResponseEntity<ApiResponse<Map<String, Object>>> options() {
        return ResponseEntity.ok(ApiResponse.ok(messaging.options(), "Options"));
    }

    @GetMapping("/audience")
    public ResponseEntity<ApiResponse<Map<String, Object>>> audience(@RequestParam("audience") String audience,
                                                                    @RequestParam(name = "classId", required = false) Long classId) {
        return ResponseEntity.ok(ApiResponse.ok(messaging.count(audience, classId), "Audience"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> send(@RequestBody MessagingService.SendInput in) {
        Map<String, Object> m = messaging.create(in);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(m, "SENT".equals(String.valueOf(m.get("status"))) ? "Message sent" : "Reminder scheduled"));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancel(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(messaging.cancel(id), "Cancelled"));
    }
}
