package com.fonja.verification.entity;

/** Government identity records supported by the initial VerifyMe integration. */
public enum IdentityDocumentType {
    NIN("nin"),
    DRIVERS_LICENSE("drivers_license"),
    VOTERS_CARD("vin");

    private final String apiPath;

    IdentityDocumentType(String apiPath) {
        this.apiPath = apiPath;
    }

    public String apiPath() {
        return apiPath;
    }
}
