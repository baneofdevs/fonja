package com.fonja.admin.controller;

import com.fonja.admin.dto.AdminOverviewResponse;
import com.fonja.admin.dto.AdminUserResponse;
import com.fonja.admin.service.AdminService;
import com.fonja.common.response.CustomResponse;
import com.fonja.common.security.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/overview")
    public CustomResponse<AdminOverviewResponse> overview() {
        return CustomResponse.success(adminService.overview());
    }

    @GetMapping("/admins")
    public CustomResponse<List<AdminUserResponse>> admins() {
        return CustomResponse.success(adminService.admins());
    }

    @PostMapping("/admins")
    public CustomResponse<AdminUserResponse> grantByEmail(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody GrantAdminRequest request) {
        return CustomResponse.success(
                "Administrator access granted", adminService.grantAdminByEmail(request.email()));
    }

    @PostMapping("/admins/{userId}")
    public CustomResponse<AdminUserResponse> grant(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long userId) {
        return CustomResponse.success(
                "Administrator access granted",
                adminService.grantAdmin(JwtService.userIdFrom(jwt), userId));
    }

    @DeleteMapping("/admins/{userId}")
    public CustomResponse<AdminUserResponse> revoke(
            @AuthenticationPrincipal Jwt jwt, @PathVariable Long userId) {
        return CustomResponse.success(
                "Administrator access revoked",
                adminService.revokeAdmin(JwtService.userIdFrom(jwt), userId));
    }

    public record GrantAdminRequest(@NotBlank @Email String email) {}
}
