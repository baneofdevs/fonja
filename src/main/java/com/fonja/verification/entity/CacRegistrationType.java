package com.fonja.verification.entity;

/** VerifyMe's CAC registration categories. */
public enum CacRegistrationType {
    LIMITED_COMPANY("limited_company"),
    BUSINESS_NAME("business"),
    INCORPORATED_TRUSTEE("incorprated_trustee");

    private final String apiValue;

    CacRegistrationType(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }
}
