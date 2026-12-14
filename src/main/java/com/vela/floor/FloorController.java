package com.vela.floor;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Help requests, timers and the floor dashboard. */
@RestController
@RequestMapping("/api/v1/floor")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class FloorController {

    private final FloorService floor;

    public record AdjustRequest(Integer minutes) {}

    // ---- help requests

    @PostMapping("/help")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ask(@RequestBody FloorService.HelpInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(floor.ask(in), "Help request sent"));
    }

    @GetMapping("/help/mine")
    public ResponseEntity<ApiResponse<Map<String, Object>>> myHelp() {
        return ResponseEntity.ok(ApiResponse.ok(floor.myHelp(), "My help requests"));
    }

    @GetMapping("/help")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> openHelp(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(floor.openHelp(salonId), "Open help requests"));
    }

    @PostMapping("/help/{id}/cancel")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancel(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(floor.cancel(id), "Help request cancelled"));
    }

    /** action: seen, on-the-way or done */
    @PostMapping("/help/{id}/{action}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> respond(@PathVariable("id") Long id, @PathVariable("action") String action) {
        return ResponseEntity.ok(ApiResponse.ok(floor.respond(id, action), "Help request updated"));
    }

    // ---- timers

    @GetMapping("/timers/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myTimers() {
        return ResponseEntity.ok(ApiResponse.ok(floor.myTimers(), "My timers"));
    }

    @PostMapping("/timers")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestBody FloorService.TimerInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(floor.createTimer(in), "Timer started"));
    }

    @PostMapping("/timers/{id}/adjust")
    public ResponseEntity<ApiResponse<Map<String, Object>>> adjust(@PathVariable("id") Long id, @RequestBody AdjustRequest in) {
        return ResponseEntity.ok(ApiResponse.ok(floor.adjust(id, in == null ? null : in.minutes()), "Timer changed"));
    }

    @PostMapping("/timers/{id}/pause")
    public ResponseEntity<ApiResponse<Map<String, Object>>> pause(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(floor.pause(id), "Timer paused"));
    }

    @PostMapping("/timers/{id}/resume")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resume(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(floor.resume(id), "Timer running"));
    }

    @PostMapping("/timers/{id}/restart")
    public ResponseEntity<ApiResponse<Map<String, Object>>> restart(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(floor.restart(id), "Timer restarted"));
    }

    @DeleteMapping("/timers/{id}")
    public ResponseEntity<ApiResponse<Void>> clear(@PathVariable("id") Long id) {
        floor.clear(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Timer cleared"));
    }

    // ---- floor dashboard

    @GetMapping("/dashboard")
    public ResponseEntity<ApiResponse<Map<String, Object>>> dashboard(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(floor.dashboard(salonId), "Floor dashboard"));
    }
}
