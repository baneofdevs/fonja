package com.fonja.donation.repository;

import com.fonja.donation.dto.CampaignFunding;
import com.fonja.donation.dto.DonationTotals;
import com.fonja.donation.entity.Donation;
import com.fonja.donation.entity.DonationStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DonationRepository extends JpaRepository<Donation, Long> {

    /** The unique gateway reference makes webhook retries resolve to the same donation. */
    Optional<Donation> findByGatewayReference(String gatewayReference);

    /** Fallback when CyberPay accepted initiation before its reference was saved. */
    Optional<Donation> findByMerchantReference(String merchantReference);

    /** Bounded sweep batch; skips active checkouts and old unresolved donations. */
    List<Donation> findTop100ByStatusAndCreatedAtBetweenOrderByCreatedAtAsc(
            DonationStatus status, Instant from, Instant to);

    /** How many donations the sweep has given up on, for the one warning line it logs per run. */
    long countByStatusAndCreatedAtBefore(DonationStatus status, Instant before);

    long countByStatusAndCreatedAtBetween(DonationStatus status, Instant from, Instant to);

    @Query("select coalesce(sum(d.amount), 0) from Donation d where d.status = :status")
    BigDecimal sumAmountByStatus(@Param("status") DonationStatus status);

    /** Aggregates feed totals in one query; missing campaigns have zero raised. */
    @Query(
            "select new com.fonja.donation.dto.CampaignFunding("
                    + "d.campaign.id, sum(d.amount), count(d))"
                    + " from Donation d"
                    + " where d.status = :status and d.campaign.id in :campaignIds"
                    + " group by d.campaign.id")
    List<CampaignFunding> fundingByCampaignIds(
            @Param("campaignIds") Collection<Long> campaignIds,
            @Param("status") DonationStatus status);

    /** A donor's own history, every status — a pending checkout belongs on their list too. */
    @EntityGraph(attributePaths = "campaign")
    Page<Donation> findByDonorIdOrderByCreatedAtDesc(Long donorId, Pageable pageable);

    /** Settled donations to every campaign a creator owns, newest first. */
    @EntityGraph(attributePaths = {"campaign", "donor"})
    Page<Donation> findByCampaignCreatorIdAndStatusOrderByCreatedAtDesc(
            Long creatorId, DonationStatus status, Pageable pageable);

    /** A campaign's supporter list — settled only; nobody is thanked for an abandoned checkout. */
    @EntityGraph(attributePaths = {"campaign", "donor"})
    Page<Donation> findByCampaignIdAndStatusOrderByCreatedAtDesc(
            Long campaignId, DonationStatus status, Pageable pageable);

    @Query(
            "select new com.fonja.donation.dto.DonationTotals(coalesce(sum(d.amount), 0), count(d))"
                    + " from Donation d where d.donor.id = :userId and d.status = :status")
    DonationTotals totalsGivenBy(
            @Param("userId") Long userId, @Param("status") DonationStatus status);

    @Query(
            "select new com.fonja.donation.dto.DonationTotals(coalesce(sum(d.amount), 0), count(d))"
                    + " from Donation d"
                    + " where d.campaign.creator.id = :userId and d.status = :status")
    DonationTotals totalsReceivedBy(
            @Param("userId") Long userId, @Param("status") DonationStatus status);

    @Query(
            "select count(distinct d.donor.id) from Donation d"
                    + " where d.campaign.creator.id = :userId and d.status = :status")
    long countDistinctDonorsFor(
            @Param("userId") Long userId, @Param("status") DonationStatus status);

    /** Which of these users have a settled donation to the campaign — one query for a page. */
    @Query(
            "select distinct d.donor.id from Donation d"
                    + " where d.campaign.id = :campaignId and d.donor.id in :userIds"
                    + " and d.status = :status")
    List<Long> findDonorIdsAmong(
            @Param("campaignId") Long campaignId,
            @Param("userIds") Collection<Long> userIds,
            @Param("status") DonationStatus status);
}
