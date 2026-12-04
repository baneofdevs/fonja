package com.fonja.verification.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The legal account holder name an admin read from the approved identity documents. */
public record VerifiedPayoutNameRequest(
        @NotBlank(message = "verifiedPayoutName is required")
                @Size(max = 255, message = "verifiedPayoutName must be at most 255 characters")
                String verifiedPayoutName) {}
