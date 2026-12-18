package com.vela.school;

import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuthResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** One login across several schools: my schools, switching, invites, and each school's members from other schools. */
@RestController
@RequestMapping("/api/v1/memberships")
@RequiredArgsConstructor
public class MembershipController {

    private final MembershipService memberships;

    public record SwitchInput(Long salonId) {}

    public record RoleInput(String role, Long customRoleId) {}

    public record LinkInput(Long userId, Long salonId, String role, Long customRoleId) {}

    @GetMapping("/mine")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mine() {
        return ResponseEntity.ok(ApiResponse.ok(memberships.mine(), "Your schools"));
    }

    @PostMapping("/switch")
    public ResponseEntity<ApiResponse<AuthResponse>> switchTo(@RequestBody SwitchInput in) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.switchTo(in == null ? null : in.salonId()), "Switched school"));
    }

    @PostMapping("/{id}/accept")
    public ResponseEntity<ApiResponse<Map<String, Object>>> accept(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.accept(id), "Invite accepted"));
    }

    @PostMapping("/{id}/decline")
    public ResponseEntity<ApiResponse<String>> decline(@PathVariable("id") Long id) {
        memberships.decline(id);
        return ResponseEntity.ok(ApiResponse.ok("Declined", "Invite declined"));
    }

    @PostMapping("/invite")
    public ResponseEntity<ApiResponse<Map<String, Object>>> invite(@RequestBody MembershipService.InviteInput in) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.invite(in), "Invite sent"));
    }

    @GetMapping("/school")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> others(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.others(salonId), "Members from other schools"));
    }

    @PutMapping("/{id}/role")
    public ResponseEntity<ApiResponse<Map<String, Object>>> role(@PathVariable("id") Long id, @RequestBody RoleInput in) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.changeRole(id, in.role(), in.customRoleId()), "Role changed"));
    }

    @PostMapping("/{id}/end")
    public ResponseEntity<ApiResponse<Map<String, Object>>> end(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.end(id), "Removed from the school"));
    }

    @PostMapping("/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> link(@RequestBody LinkInput in) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.adminLink(in.userId(), in.salonId(), in.role(), in.customRoleId()), "Linked"));
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> schoolsOf(@PathVariable("userId") Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.schoolsOf(userId), "Schools"));
    }
}
