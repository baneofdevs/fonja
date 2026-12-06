package com.fonja.dashboard.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Settled gross donations to this creator's campaigns, bucketed in Nigeria calendar days. */
public record FundraisingChartResponse(
        int days, BigDecimal total, BigDecimal max, List<Bucket> buckets) {

    public record Bucket(Instant start, Instant end, BigDecimal amount, long count) {}
}
