package com.fonja.verification.dto;

import com.fonja.verification.entity.CacRegistrationType;
import com.fonja.verification.entity.IdentityDocumentType;
import java.time.LocalDate;

/** Only fields for the selected verification type are required; the service checks that rule. */
public record VerifyIdentityRequest(
        IdentityDocumentType identityType,
        String identityNumber,
        String firstName,
        String lastName,
        LocalDate dateOfBirth,
        CacRegistrationType cacType,
        String registeredName) {}
