package com.fonja.dashboard.service;

import com.fonja.campaign.service.CampaignService;
import com.fonja.campaign.service.CampaignService.DashboardCounts;
import com.fonja.common.exception.ApiException;
import com.fonja.dashboard.dto.DashboardOverviewResponse;
import com.fonja.dashboard.dto.DashboardOverviewResponse.CampaignTrend;
import com.fonja.dashboard.dto.FundraisingChartResponse;
import com.fonja.dashboard.dto.FundraisingChartResponse.Bucket;
import com.fonja.dashboard.repository.DashboardAnalyticsRepository;
import com.fonja.dashboard.repository.DashboardAnalyticsRepository.DailyFunding;
import com.fonja.donation.service.DonationService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private static final ZoneOffset NIGERIA = ZoneOffset.ofHours(1);
    private static final int TREND_DAYS = 30;

    private final DonationService donations;
    private final CampaignService campaigns;
    private final DashboardAnalyticsRepository analytics;

    public DashboardService(
            DonationService donations,
            CampaignService campaigns,
            DashboardAnalyticsRepository analytics) {
        this.donations = donations;
        this.campaigns = campaigns;
        this.analytics = analytics;
    }

    @Transactional(readOnly = true)
    public DashboardOverviewResponse overview(Long userId) {
        return overview(userId, Instant.now());
    }

    DashboardOverviewResponse overview(Long userId, Instant now) {
        Instant currentStart =
                LocalDate.ofInstant(now, NIGERIA)
                        .minusDays(TREND_DAYS - 1)
                        .atStartOfDay(NIGERIA)
                        .toInstant();
        Instant previousStart = currentStart.minusSeconds(TREND_DAYS * 86_400L);
        DashboardCounts counts =
                campaigns.dashboardCounts(userId, currentStart, previousStart, now);
        return new DashboardOverviewResponse(
                donations.summary(userId),
                counts.total(),
                trend(counts.current(), counts.previous()),
                campaigns.getCampaignsForUser(userId, PageRequest.of(0, 4)).getContent(),
                analytics.recentDonations(userId, now));
    }

    private static CampaignTrend trend(long current, long previous) {
        if (current == previous) return null;
        if (previous == 0) return new CampaignTrend("up", "New activity in last 30 days");
        BigDecimal percent =
                BigDecimal.valueOf(current - previous)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(previous), 1, RoundingMode.HALF_UP)
                        .stripTrailingZeros();
        String label =
                (current > previous ? "+" : "−")
                        + percent.abs().toPlainString()
                        + "% in last 30 days";
        return new CampaignTrend(current > previous ? "up" : "down", label);
    }

    @Transactional(readOnly = true)
    public FundraisingChartResponse fundraising(Long userId, int days) {
        return fundraising(userId, days, Instant.now());
    }

    FundraisingChartResponse fundraising(Long userId, int days, Instant now) {
        if (days != 7 && days != 30 && days != 90) {
            throw ApiException.badRequest("days must be 7, 30, or 90");
        }
        LocalDate firstDay = LocalDate.ofInstant(now, NIGERIA).minusDays(days - 1);
        Instant start = firstDay.atStartOfDay(NIGERIA).toInstant();
        Map<LocalDate, DailyFunding> byDay = new HashMap<>();
        for (DailyFunding daily : analytics.dailyFunding(userId, start, now)) {
            byDay.put(daily.day(), daily);
        }
        int bucketDays = days <= 30 ? 1 : (int) Math.ceil(days / 20.0);
        List<Bucket> buckets = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal max = BigDecimal.ZERO;
        for (int offset = 0; offset < days; offset += bucketDays) {
            LocalDate day = firstDay.plusDays(offset);
            LocalDate next = day.plusDays(Math.min(bucketDays, days - offset));
            BigDecimal amount = BigDecimal.ZERO;
            long count = 0;
            for (LocalDate cursor = day; cursor.isBefore(next); cursor = cursor.plusDays(1)) {
                DailyFunding daily = byDay.get(cursor);
                if (daily != null) {
                    amount = amount.add(daily.amount());
                    count += daily.count();
                }
            }
            buckets.add(
                    new Bucket(
                            day.atStartOfDay(NIGERIA).toInstant(),
                            next.atStartOfDay(NIGERIA).toInstant().isAfter(now)
                                    ? now
                                    : next.atStartOfDay(NIGERIA).toInstant(),
                            amount,
                            count));
            total = total.add(amount);
            max = max.max(amount);
        }
        return new FundraisingChartResponse(days, total, max, List.copyOf(buckets));
    }
}
