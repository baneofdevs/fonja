package com.fonja.payout.dto;

import com.fonja.payout.entity.BankAccount;
import java.time.Instant;

/** Linked account with a masked number; null {@code verifiedAt} blocks withdrawals. */
public record BankAccountResponse(
        Long id,
        String accountName,
        String accountNumber,
        String bankCode,
        String bankName,
        boolean verified,
        Instant verifiedAt) {

    public static BankAccountResponse from(BankAccount account) {
        return new BankAccountResponse(
                account.getId(),
                account.getAccountName(),
                account.maskedAccountNumber(),
                account.getBankCode(),
                account.getBankName(),
                account.isVerified(),
                account.getVerifiedAt());
    }
}
