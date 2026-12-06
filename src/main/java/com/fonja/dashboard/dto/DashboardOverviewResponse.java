package com.fonja.dashboard.dto;

import com.fonja.campaign.dto.CampaignResponse;
import com.fonja.donation.dto.DonationSummaryResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** The signed-in user's all-time dashboard totals and bounded recent activity. */
public record DashboardOverviewResponse(
        DonationSummaryResponse donations,
        long campaignCount,
        CampaignTrend campaignTrend,
        List<CampaignResponse> latestCampaigns,
        List<RecentDonation> recentDonations) {

    /** Null when the two compared periods have the same number of new campaigns. */
    public record CampaignTrend(String direction, String label) {}

    /** Identical donations from one donor to one campaign on one Lagos day are grouped. */
    public record RecentDonation(
            long id,
            long campaignId,
            String campaignTitle,
            String donorName,
            BigDecimal amount,
            String currency,
            long count,
            Instant createdAt) {}
}
