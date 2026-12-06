package com.fonja.admin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record AdminOverviewResponse(
        long totalUsers,
        long verifiedCreators,
        long pendingCampaigns,
        long pendingVerifications,
        long approvedVerifications,
        long rejectedVerifications,
        long openPayouts,
        BigDecimal settledDonationVolume,
        List<TrendPoint> trends) {

    public record TrendPoint(LocalDate date, long newUsers, long settledDonations) {}
}
