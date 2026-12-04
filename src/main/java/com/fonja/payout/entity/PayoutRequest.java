package com.fonja.payout.entity;

import com.fonja.user.entity.User;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import org.hibernate.annotations.CreationTimestamp;

/** Tracks a reserved withdrawal through dispatch and settlement. */
@Entity
@Table(name = "payout_requests")
@Getter
public class PayoutRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "creator_id", nullable = false)
    private User creator;

    /** The account this payout was aimed at, as it stood when the request was made. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bank_account_id")
    private BankAccount bankAccount;

    // Requested amount, before the flat withdrawal fee
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    // Flat 200 NGN, per BRD
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal fee;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PayoutStatus status;

    /** Stable reference for reconciling gateway results after an incomplete local commit. */
    @Column(name = "merchant_reference", nullable = false, unique = true, updatable = false)
    private String merchantReference;

    @Column(name = "gateway_reference", unique = true)
    private String gatewayReference; // nullable until CyberPay assigns one

    /** Why a FAILED payout failed, for the creator and for whoever has to explain it to them. */
    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @CreationTimestamp
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    /** Committed before dispatch; an uncertain instruction is never sent automatically twice. */
    @Column(name = "dispatch_attempted_at")
    private Instant dispatchAttemptedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected PayoutRequest() {
        // JPA
    }

    public PayoutRequest(
            User creator,
            BankAccount bankAccount,
            BigDecimal amount,
            BigDecimal fee,
            String merchantReference) {
        this.creator = creator;
        this.bankAccount = bankAccount;
        this.amount = amount;
        this.fee = fee;
        this.merchantReference = merchantReference;
        this.status = PayoutStatus.REQUESTED;
    }

    /** What leaves the creator's balance: the amount they asked for plus the flat fee. */
    public BigDecimal getTotalReserved() {
        return amount.add(fee);
    }

    public boolean isTerminal() {
        return status == PayoutStatus.PAID || status == PayoutStatus.FAILED;
    }

    /** Claims the single automatic dispatch attempt. */
    public boolean claimForDispatch() {
        if (status != PayoutStatus.REQUESTED || dispatchAttemptedAt != null) {
            return false;
        }
        this.dispatchAttemptedAt = Instant.now();
        return true;
    }

    /** Marks an instruction whose gateway outcome may still be unknown. */
    public void markProcessing(String gatewayReference) {
        requireStatus(PayoutStatus.REQUESTED, "sent to the gateway");
        this.status = PayoutStatus.PROCESSING;
        this.gatewayReference = gatewayReference;
    }

    /** Terminal, and the reserve written at request time simply stands. */
    public void markPaid() {
        requireNotTerminal("marked paid");
        this.status = PayoutStatus.PAID;
        this.completedAt = Instant.now();
    }

    /** Failure requires the caller to reverse the ledger reserve. */
    public void markFailed(String reason) {
        requireNotTerminal("marked failed");
        this.status = PayoutStatus.FAILED;
        this.failureReason = reason;
        this.completedAt = Instant.now();
    }

    private void requireStatus(PayoutStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException(
                    "Payout " + id + " is " + status + ", only " + expected + " may be " + action);
        }
    }

    private void requireNotTerminal(String action) {
        if (isTerminal()) {
            throw new IllegalStateException(
                    "Payout " + id + " is already " + status + " and cannot be " + action);
        }
    }
}
