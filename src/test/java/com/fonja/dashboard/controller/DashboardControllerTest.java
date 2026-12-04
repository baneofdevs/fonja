package com.fonja.dashboard.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fonja.common.config.SecurityConfig;
import com.fonja.common.exception.GlobalExceptionHandler;
import com.fonja.common.security.OAuth2LoginSuccessHandler;
import com.fonja.dashboard.dto.DashboardOverviewResponse;
import com.fonja.dashboard.dto.FundraisingChartResponse;
import com.fonja.dashboard.service.DashboardService;
import com.fonja.donation.dto.DonationSummaryResponse;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = DashboardController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(
        properties = {
            "fonja.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes",
            "spring.security.oauth2.client.registration.google.client-id=test-client",
            "spring.security.oauth2.client.registration.google.client-secret=test-secret"
        })
class DashboardControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private DashboardService dashboard;
    @MockitoBean private OAuth2LoginSuccessHandler oAuth2LoginSuccessHandler;

    @Test
    void bothAnalyticsEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard/overview")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/dashboard/fundraising")).andExpect(status().isUnauthorized());
    }

    @Test
    void analyticsAreScopedToTheJwtSubject() throws Exception {
        when(dashboard.overview(42L))
                .thenReturn(
                        new DashboardOverviewResponse(
                                new DonationSummaryResponse(
                                        BigDecimal.ZERO, 0, new BigDecimal("5000.00"), 1, 1),
                                2,
                                null,
                                List.of(),
                                List.of()));
        when(dashboard.fundraising(42L, 7))
                .thenReturn(
                        new FundraisingChartResponse(
                                7,
                                new BigDecimal("5000.00"),
                                new BigDecimal("5000.00"),
                                List.of()));

        mockMvc.perform(
                        get("/api/v1/dashboard/overview")
                                .with(jwt().jwt(builder -> builder.subject("42"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.responseData.donations.totalReceived").value(5000.00))
                .andExpect(jsonPath("$.responseData.campaignCount").value(2));
        mockMvc.perform(
                        get("/api/v1/dashboard/fundraising?days=7")
                                .with(jwt().jwt(builder -> builder.subject("42"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.responseData.days").value(7));
        verify(dashboard).overview(42L);
        verify(dashboard).fundraising(42L, 7);
    }
}
