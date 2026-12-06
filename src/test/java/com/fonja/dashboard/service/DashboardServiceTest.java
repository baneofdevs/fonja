package com.fonja.dashboard.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fonja.campaign.service.CampaignService;
import com.fonja.campaign.service.CampaignService.DashboardCounts;
import com.fonja.common.exception.ApiException;
import com.fonja.dashboard.dto.DashboardOverviewResponse;
import com.fonja.dashboard.dto.FundraisingChartResponse;
import com.fonja.dashboard.repository.DashboardAnalyticsRepository;
import com.fonja.dashboard.repository.DashboardAnalyticsRepository.DailyFunding;
import com.fonja.donation.dto.DonationSummaryResponse;
import com.fonja.donation.service.DonationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

    private static final Long USER_ID = 42L;
    private static final Instant NOW = Instant.parse("2026-11-29T00:30:00Z");

    @Mock private DonationService donations;
    @Mock private CampaignService campaigns;
    @Mock private DashboardAnalyticsRepository analytics;

    private DashboardService service;

    @BeforeEach
    void setUp() {
        service = new DashboardService(donations, campaigns, analytics);
    }

    @Test
    void overviewUsesTheSignedInUserAndComparesNigeriaCalendarPeriods() {
        DonationSummaryResponse summary =
                new DonationSummaryResponse(
                        new BigDecimal("12500.00"), 2, new BigDecimal("187500.00"), 8, 6);
        when(donations.summary(USER_ID)).thenReturn(summary);
        when(campaigns.getCampaignsForUser(USER_ID, PageRequest.of(0, 4)))
                .thenReturn(new PageImpl<>(List.of()));
        when(analytics.recentDonations(USER_ID, NOW)).thenReturn(List.of());
        Instant currentStart = Instant.parse("2026-10-30T23:00:00Z");
        Instant previousStart = Instant.parse("2026-09-30T23:00:00Z");
        when(campaigns.dashboardCounts(USER_ID, currentStart, previousStart, NOW))
                .thenReturn(new DashboardCounts(7, 2, 1));

        DashboardOverviewResponse result = service.overview(USER_ID, NOW);

        assertThat(result.donations()).isSameAs(summary);
        assertThat(result.campaignCount()).isEqualTo(7);
        assertThat(result.campaignTrend().direction()).isEqualTo("up");
        assertThat(result.campaignTrend().label()).isEqualTo("+100% in last 30 days");
        verify(analytics).recentDonations(USER_ID, NOW);
    }

    @Test
    void chartBucketsSettledDailyAggregatesAtNigeriaMidnight() {
        Instant first = Instant.parse("2026-11-22T23:00:00Z");
        when(analytics.dailyFunding(USER_ID, first, NOW))
                .thenReturn(
                        List.of(
                                new DailyFunding(
                                        LocalDate.parse("2026-11-23"),
                                        new BigDecimal("12500.00"),
                                        2),
                                new DailyFunding(
                                        LocalDate.parse("2026-11-29"),
                                        new BigDecimal("7500.00"),
                                        1)));

        FundraisingChartResponse result = service.fundraising(USER_ID, 7, NOW);

        assertThat(result.buckets()).hasSize(7);
        assertThat(result.buckets().get(0).start()).isEqualTo(first);
        assertThat(result.buckets().get(0).amount()).isEqualByComparingTo("12500.00");
        assertThat(result.buckets().get(1).amount()).isEqualByComparingTo("0");
        assertThat(result.buckets().get(6).end()).isEqualTo(NOW);
        assertThat(result.total()).isEqualByComparingTo("20000.00");
        assertThat(result.max()).isEqualByComparingTo("12500.00");
    }

    @Test
    void rejectsUnsupportedChartRangesBeforeQuerying() {
        assertThatThrownBy(() -> service.fundraising(USER_ID, 365, NOW))
                .isInstanceOf(ApiException.class)
                .hasMessage("days must be 7, 30, or 90");
        verifyNoInteractions(analytics);
    }
}
