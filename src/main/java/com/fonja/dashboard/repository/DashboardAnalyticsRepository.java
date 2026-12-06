package com.fonja.dashboard.repository;

import com.fonja.dashboard.dto.DashboardOverviewResponse.RecentDonation;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Database aggregates for the dashboard; neither query loads full donation history into Java. */
@Repository
public class DashboardAnalyticsRepository {

    private final JdbcTemplate jdbc;

    public DashboardAnalyticsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record DailyFunding(LocalDate day, BigDecimal amount, long count) {}

    public List<DailyFunding> dailyFunding(Long creatorId, Instant start, Instant end) {
        return jdbc.query(
                """
                SELECT DATE(DATE_ADD(d.created_at, INTERVAL 1 HOUR)) AS donation_day,
                       COALESCE(SUM(d.amount), 0) AS amount,
                       COUNT(*) AS donation_count
                  FROM donations d
                  JOIN campaigns c ON c.id = d.campaign_id
                 WHERE c.creator_id = ? AND d.status = 'SUCCESS'
                   AND d.created_at >= ? AND d.created_at < ?
                 GROUP BY DATE(DATE_ADD(d.created_at, INTERVAL 1 HOUR))
                 ORDER BY donation_day
                """,
                (rs, row) ->
                        new DailyFunding(
                                rs.getObject("donation_day", LocalDate.class),
                                rs.getBigDecimal("amount"),
                                rs.getLong("donation_count")),
                creatorId,
                utc(start),
                utc(end));
    }

    public List<RecentDonation> recentDonations(Long creatorId, Instant end) {
        return jdbc.query(
                """
                SELECT MAX(d.id) AS id,
                       d.campaign_id,
                       MAX(c.title) AS campaign_title,
                       MAX(CONCAT(u.first_name, ' ', u.last_name)) AS donor_name,
                       SUM(d.amount) AS amount,
                       d.currency,
                       COUNT(*) AS donation_count,
                       MAX(d.created_at) AS last_created_at
                  FROM donations d
                  JOIN campaigns c ON c.id = d.campaign_id
                  JOIN users u ON u.id = d.donor_id
                 WHERE c.creator_id = ? AND d.status = 'SUCCESS' AND d.created_at < ?
                 GROUP BY d.donor_id, d.campaign_id, d.amount, d.currency,
                          DATE(DATE_ADD(d.created_at, INTERVAL 1 HOUR))
                 ORDER BY last_created_at DESC, id DESC
                 LIMIT 3
                """,
                (rs, row) ->
                        new RecentDonation(
                                rs.getLong("id"),
                                rs.getLong("campaign_id"),
                                rs.getString("campaign_title"),
                                rs.getString("donor_name"),
                                rs.getBigDecimal("amount"),
                                rs.getString("currency"),
                                rs.getLong("donation_count"),
                                rs.getObject("last_created_at", LocalDateTime.class)
                                        .toInstant(ZoneOffset.UTC)),
                creatorId,
                utc(end));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
