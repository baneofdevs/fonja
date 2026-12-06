package com.fonja.campaign.repository;

import com.fonja.campaign.entity.Campaign;
import com.fonja.campaign.entity.CampaignLifecycleState;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CampaignRepository extends JpaRepository<Campaign, Long> {

    /** Shared feed filters; null category or query means any. */
    String PUBLIC_FEED_WHERE =
            " where c.lifecycleState = :state"
                    + " and (:category is null or c.category.slug = :category)"
                    + " and (:q is null"
                    + "      or lower(c.title) like lower(concat('%', :q, '%'))"
                    + "      or lower(c.location) like lower(concat('%', :q, '%')))";

    String PUBLIC_FEED_COUNT = "select count(c) from Campaign c" + PUBLIC_FEED_WHERE;

    @EntityGraph(attributePaths = {"creator", "category"})
    Page<Campaign> findByCreatorIdAndLifecycleStateNotOrderByCreatedAtDesc(
            Long creatorId, CampaignLifecycleState excludedState, Pageable pageable);

    @EntityGraph(attributePaths = {"creator", "category"})
    Page<Campaign> findByLifecycleStateOrderBySubmittedAtAsc(
            CampaignLifecycleState lifecycleState, Pageable pageable);

    long countByLifecycleState(CampaignLifecycleState lifecycleState);

    long countByCreatorIdAndLifecycleStateNot(Long creatorId, CampaignLifecycleState excludedState);

    long countByCreatorIdAndLifecycleStateNotAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            Long creatorId, CampaignLifecycleState excludedState, Instant start, Instant end);

    /** Batch fed to the expiry sweep — capped so one pass can't pull an unbounded result set. */
    List<Campaign> findTop200ByLifecycleStateAndDeadlineLessThanEqual(
            CampaignLifecycleState lifecycleState, Instant cutoff);

    /** Fetches creators with feed cards to avoid an N+1 query. */
    @Query(
            value =
                    "select c from Campaign c join fetch c.creator join fetch c.category"
                            + PUBLIC_FEED_WHERE,
            countQuery = PUBLIC_FEED_COUNT)
    Page<Campaign> findPublicFeed(
            @Param("state") CampaignLifecycleState state,
            @Param("category") String category,
            @Param("q") String q,
            Pageable pageable);

    /** Raised-amount order; callers must pass an unsorted pageable. */
    @Query(
            value =
                    "select c from Campaign c join fetch c.creator join fetch c.category"
                            + PUBLIC_FEED_WHERE
                            + " order by (select coalesce(sum(d.amount), 0)"
                            + "           from Donation d"
                            + "           where d.campaign = c"
                            + "           and d.status = com.fonja.donation.entity.DonationStatus.SUCCESS)"
                            + " desc, c.approvedAt desc, c.id desc",
            countQuery = PUBLIC_FEED_COUNT)
    Page<Campaign> findPublicFeedByMostRaised(
            @Param("state") CampaignLifecycleState state,
            @Param("category") String category,
            @Param("q") String q,
            Pageable pageable);
}
