package com.fonja.payout.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BankAccountNameMatcherTest {

    @Test
    void acceptsOrderCaseAndPunctuationDifferences() {
        assertThat(
                        BankAccountNameMatcher.matches(
                                "JOSEPH, Adesanya Oluwatobi", "Adesanya Oluwatobi Joseph"))
                .isTrue();
    }

    @Test
    void refusesMissingOrDifferentNames() {
        assertThat(BankAccountNameMatcher.matches("Adesanya Joseph", "Adesanya Oluwatobi Joseph"))
                .isFalse();
        assertThat(BankAccountNameMatcher.matches("  ", "  ")).isFalse();
    }
}
