package com.fonja.donation.service;

import com.fonja.common.exception.ApiException;
import com.fonja.donation.config.CyberPayConfig;
import com.fonja.donation.dto.CyberPayCheckout;
import com.fonja.donation.dto.CyberPayTransaction;
import com.fonja.user.entity.User;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** Wraps the CyberPay HTTP API — the two calls the donation flow makes. */
@Service
@EnableConfigurationProperties(CyberPayConfig.class)
public class CyberPayClient {

    private static final Logger log = LoggerFactory.getLogger(CyberPayClient.class);

    /** CyberPay quotes every amount as an integer number of kobo. See {@link #toNaira}. */
    private static final int KOBO_PER_NAIRA_EXPONENT = 2;

    private final RestClient restClient;
    private final CyberPayConfig config;

    public CyberPayClient(CyberPayConfig config) {
        this.config = config;

        // The connect timeout lives on the HttpClient and the read timeout on the factory — they
        // are two different clocks and both have to be set, or one of them is unbounded.
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(config.getConnectTimeout()).build());
        requestFactory.setReadTimeout(config.getReadTimeout());
        this.restClient =
                RestClient.builder()
                        .baseUrl(config.getBaseUrl())
                        .requestFactory(requestFactory)
                        .build();
    }

    /** Starts hosted checkout; Fonja never handles card details. */
    public CyberPayCheckout initiatePayment(
            String merchantReference,
            BigDecimal amount,
            String currency,
            String description,
            User donor) {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("Currency", currency);
        body.put("MerchantRef", merchantReference);
        body.put("Amount", toKobo(amount));
        body.put("Description", description);
        body.put("CustomerId", String.valueOf(donor.getId()));
        body.put("CustomerName", donor.getFullName());
        body.put("CustomerEmail", donor.getEmail());
        body.put("WebhookUrl", config.getWebhookUrl());
        body.put("ReturnUrl", config.getReturnUrl());
        body.put("IntegrationKey", config.getIntegrationKey());

        JsonNode response;
        try {
            response =
                    restClient
                            .post()
                            .uri("/api/v1/payments")
                            .header("ApiKey", config.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve()
                            .body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn(
                    "CyberPay initiate failed for merchantRef={}: {}",
                    merchantReference,
                    e.toString());
            throw ApiException.gatewayUnavailable("Could not reach the payment gateway");
        }

        JsonNode data = response == null ? null : response.get("data");
        String reference = data == null ? null : data.path("transactionReference").asString(null);
        String redirectUrl = data == null ? null : data.path("redirectUrl").asString(null);

        if (reference == null
                || reference.isBlank()
                || redirectUrl == null
                || redirectUrl.isBlank()) {
            // CyberPay can reject initiation with HTTP 200 but no checkout URL.
            log.warn(
                    "CyberPay declined initiate for merchantRef={}: code={} message={}",
                    merchantReference,
                    response == null ? null : response.path("code").asString(null),
                    response == null ? null : response.path("message").asString(null));
            throw ApiException.gatewayUnavailable(
                    "The payment gateway did not return a checkout URL");
        }

        return new CyberPayCheckout(reference, redirectUrl, toNaira(data.path("charge")));
    }

    /** Re-queries payment status; {@code data.status} is the verdict. */
    public CyberPayTransaction requery(String transactionReference) {
        JsonNode body;
        try {
            body =
                    restClient
                            .get()
                            .uri("/api/v1/payments/{reference}", transactionReference)
                            // Include the key even though re-query docs omit it.
                            .header("ApiKey", config.getApiKey())
                            .retrieve()
                            .body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn(
                    "CyberPay re-query failed for reference={}: {}",
                    transactionReference,
                    e.toString());
            throw ApiException.gatewayUnavailable(
                    "Could not re-query CyberPay for " + transactionReference);
        }

        JsonNode data = body == null ? null : body.get("data");
        if (data == null || data.isNull()) {
            log.warn(
                    "CyberPay re-query for reference={} returned no data node (code={})",
                    transactionReference,
                    body == null ? null : body.path("code").asString(null));
            throw ApiException.gatewayUnavailable(
                    "CyberPay returned no transaction data for " + transactionReference);
        }

        return new CyberPayTransaction(
                data.path("reference").asString(transactionReference),
                data.path("status").asString(null),
                toNaira(data.path("amount")),
                // Payment channel is optional display metadata.
                data.path("paymentChannel").asString(null));
    }

    /** CyberPay amounts are kobo (confirmed against staging on 2026-08-27). */
    private static BigDecimal toNaira(JsonNode amount) {
        if (amount == null || !amount.isNumber()) {
            return null;
        }
        return amount.decimalValue().movePointLeft(KOBO_PER_NAIRA_EXPONENT);
    }

    /** Rejects amounts that cannot convert to whole kobo exactly. */
    private static long toKobo(BigDecimal naira) {
        return naira.movePointRight(KOBO_PER_NAIRA_EXPONENT)
                .setScale(0, RoundingMode.UNNECESSARY)
                .longValueExact();
    }
}
