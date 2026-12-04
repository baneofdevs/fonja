package com.fonja.verification.repository;

import com.fonja.verification.entity.VerificationRequest;
import com.fonja.verification.entity.VerificationStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VerificationRequestRepository extends JpaRepository<VerificationRequest, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from VerificationRequest request where request.id = :id")
    Optional<VerificationRequest> findByIdForUpdate(@Param("id") Long id);

    Optional<VerificationRequest> findByUserIdAndStatus(Long userId, VerificationStatus status);

    /** The admin review queue — oldest first, so nothing sits unreviewed indefinitely. */
    Page<VerificationRequest> findByStatusOrderBySubmittedAtAsc(
            VerificationStatus status, Pageable pageable);

    Optional<VerificationRequest> findFirstByUserIdOrderBySubmittedAtDesc(Long userId);

    Optional<VerificationRequest> findFirstByUserIdAndStatusOrderByReviewedAtDesc(
            Long userId, VerificationStatus status);

    long countByStatus(VerificationStatus status);
}
