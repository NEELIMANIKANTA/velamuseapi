package com.vela.roles;

import com.vela.entity.Role;
import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Custom roles (like Director or Instructor) and their permissions. Rules live in {@link RoleService}. */
@RestController
@RequestMapping("/api/v1/roles")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roles;

    public record AssignRequest(Role baseRole, Long customRoleId) {}

    @GetMapping("/permissions")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> permissions() {
        return ResponseEntity.ok(ApiResponse.ok(roles.catalog(), "Permissions"));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me() {
        return ResponseEntity.ok(ApiResponse.ok(roles.mine(), "My permissions"));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> list(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(roles.list(salonId), "Roles"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestBody RoleService.RoleInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(roles.create(in), "Role created"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@PathVariable("id") Long id, @RequestBody RoleService.RoleInput in) {
        return ResponseEntity.ok(ApiResponse.ok(roles.update(id, in), "Role saved"));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable("id") Long id) {
        roles.delete(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Role deleted"));
    }

    @GetMapping("/assignments")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> assignments(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(roles.assignmentsIn(salonId), "Roles held"));
    }

    @PutMapping("/assignments/{userId}")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> assign(@PathVariable("userId") Long userId, @RequestBody AssignRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(roles.assign(userId, r.baseRole(), r.customRoleId()), "Role given"));
    }
}
