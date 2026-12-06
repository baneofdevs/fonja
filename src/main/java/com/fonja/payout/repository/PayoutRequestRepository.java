package com.fonja.payout.repository;

import com.fonja.payout.entity.PayoutRequest;
import com.fonja.payout.entity.PayoutStatus;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayoutRequestRepository extends JpaRepository<PayoutRequest, Long> {

    /** A creator's own withdrawal history, newest first. */
    Page<PayoutRequest> findByCreatorIdOrderByRequestedAtDesc(Long creatorId, Pageable pageable);

    /** Oldest open payouts for admin review. */
    Page<PayoutRequest> findByStatusInOrderByRequestedAtAsc(
            List<PayoutStatus> statuses, Pageable pageable);

    /** Oldest unattempted payouts; timed-out dispatches stay excluded to avoid duplicates. */
    List<PayoutRequest> findTop50ByStatusAndDispatchAttemptedAtIsNullOrderByRequestedAtAsc(
            PayoutStatus status);

    /** Payouts a human needs to look at: sent once, with no answer, and no safe automatic retry. */
    long countByStatusAndDispatchAttemptedAtIsNotNull(PayoutStatus status);

    long countByStatus(PayoutStatus status);

    long countByStatusIn(List<PayoutStatus> statuses);

    boolean existsByCreatorIdAndStatusIn(Long creatorId, List<PayoutStatus> statuses);
}
