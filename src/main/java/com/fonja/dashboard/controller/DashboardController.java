package com.fonja.dashboard.controller;

import com.fonja.common.response.CustomResponse;
import com.fonja.common.security.JwtService;
import com.fonja.dashboard.dto.DashboardOverviewResponse;
import com.fonja.dashboard.dto.FundraisingChartResponse;
import com.fonja.dashboard.service.DashboardService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only, JWT-scoped analytics for the signed-in user's dashboard. */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboard;

    public DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/overview")
    public CustomResponse<DashboardOverviewResponse> overview(@AuthenticationPrincipal Jwt jwt) {
        return CustomResponse.success(dashboard.overview(JwtService.userIdFrom(jwt)));
    }

    @GetMapping("/fundraising")
    public CustomResponse<FundraisingChartResponse> fundraising(
            @AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "90") int days) {
        return CustomResponse.success(dashboard.fundraising(JwtService.userIdFrom(jwt), days));
    }
}
