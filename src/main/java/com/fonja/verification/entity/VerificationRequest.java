package com.fonja.verification.entity;

import com.fonja.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "verification_requests")
public class VerificationRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VerificationType type;

    @Column(name = "registration_number")
    private String registrationNumber; // business/NGO only

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VerificationStatus status;

    @Column(name = "rejection_reason")
    private String rejectionReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private User reviewedBy;

    @CreationTimestamp
    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    /** Registry name for automated approval, or the name an admin confirmed on ID evidence. */
    @Column(name = "verified_payout_name")
    private String verifiedPayoutName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payout_name_reviewed_by")
    private User payoutNameReviewedBy;

    @Column(name = "payout_name_reviewed_at")
    private Instant payoutNameReviewedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider_check_status", nullable = false)
    private ProviderCheckStatus providerCheckStatus = ProviderCheckStatus.NOT_CHECKED;

    @Column(name = "provider_checked_at")
    private Instant providerCheckedAt;

    @Column(name = "provider_check_attempts", nullable = false)
    private int providerCheckAttempts;

    protected VerificationRequest() {
        // JPA
    }

    public VerificationRequest(User user, VerificationType type, String registrationNumber) {
        this.user = user;
        this.type = type;
        this.registrationNumber = registrationNumber;
        this.status = VerificationStatus.PENDING;
        this.providerCheckStatus = ProviderCheckStatus.NOT_CHECKED;
    }

    public void recordProviderCheck(ProviderCheckStatus result) {
        requirePending();
        this.providerCheckStatus = result;
        this.providerCheckedAt = Instant.now();
        if (result == ProviderCheckStatus.NOT_MATCHED || result == ProviderCheckStatus.MATCHED) {
            this.providerCheckAttempts++;
        }
    }

    public void approveAutomatically(String verifiedName) {
        requirePending();
        if (providerCheckStatus != ProviderCheckStatus.MATCHED
                || verifiedName == null
                || verifiedName.isBlank()) {
            throw new IllegalStateException("A successful provider check is required");
        }
        this.verifiedPayoutName = verifiedName.trim();
        this.payoutNameReviewedAt = Instant.now();
        this.status = VerificationStatus.APPROVED;
        this.reviewedAt = Instant.now();
    }

    public void approve(User reviewer, String payoutName) {
        requirePending();
        recordPayoutName(reviewer, payoutName);
        this.status = VerificationStatus.APPROVED;
        this.reviewedBy = reviewer;
        this.reviewedAt = Instant.now();
    }

    /** Allows an admin to backfill or correct the name on a previously approved request. */
    public void correctPayoutName(User reviewer, String payoutName) {
        if (status != VerificationStatus.APPROVED) {
            throw new IllegalStateException(
                    "Only approved verification requests can have a payout name corrected");
        }
        recordPayoutName(reviewer, payoutName);
    }

    private void recordPayoutName(User reviewer, String payoutName) {
        if (payoutName == null || payoutName.isBlank()) {
            throw new IllegalArgumentException("A verified payout name is required");
        }
        this.verifiedPayoutName = payoutName.trim();
        this.payoutNameReviewedBy = reviewer;
        this.payoutNameReviewedAt = Instant.now();
    }

    public void reject(User reviewer, String reason) {
        requirePending();
        this.status = VerificationStatus.REJECTED;
        this.rejectionReason = reason;
        this.reviewedBy = reviewer;
        this.reviewedAt = Instant.now();
    }

    /** Review decisions are final; rejected creators submit a new request. */
    private void requirePending() {
        if (status != VerificationStatus.PENDING) {
            throw new IllegalStateException("Verification request " + id + " is already " + status);
        }
    }

    public boolean isPending() {
        return status == VerificationStatus.PENDING;
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public VerificationType getType() {
        return type;
    }

    public String getRegistrationNumber() {
        return registrationNumber;
    }

    public VerificationStatus getStatus() {
        return status;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public User getReviewedBy() {
        return reviewedBy;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public String getVerifiedPayoutName() {
        return verifiedPayoutName;
    }

    public Instant getPayoutNameReviewedAt() {
        return payoutNameReviewedAt;
    }

    public ProviderCheckStatus getProviderCheckStatus() {
        return providerCheckStatus;
    }

    public Instant getProviderCheckedAt() {
        return providerCheckedAt;
    }

    public int getProviderCheckAttempts() {
        return providerCheckAttempts;
    }
}
