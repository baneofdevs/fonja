package com.fonja.payout.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;

/** Compares the bank's name with the name an admin verified from identity documents. */
final class BankAccountNameMatcher {

    private BankAccountNameMatcher() {}

    static boolean matches(String bankName, String verifiedName) {
        if (bankName == null || verifiedName == null) {
            return false;
        }
        String[] bankTokens = tokens(bankName);
        return bankTokens.length > 0 && Arrays.equals(bankTokens, tokens(verifiedName));
    }

    private static String[] tokens(String name) {
        String normalized =
                Normalizer.normalize(name, Normalizer.Form.NFKD)
                        .replaceAll("\\p{M}+", "")
                        .toUpperCase(Locale.ROOT)
                        .replaceAll("[^A-Z0-9]+", " ")
                        .trim();
        if (normalized.isEmpty()) {
            return new String[0];
        }
        String[] tokens = normalized.split(" +");
        Arrays.sort(tokens);
        return tokens;
    }
}
