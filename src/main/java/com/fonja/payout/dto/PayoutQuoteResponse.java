package com.fonja.payout.dto;

import java.math.BigDecimal;

/** Withdrawal capacity after the fee and bank-account verification gates. */
public record PayoutQuoteResponse(
        BigDecimal available,
        BigDecimal withdrawalFee,
        BigDecimal maxWithdrawable,
        boolean canWithdraw,
        boolean bankAccountLinked) {}
