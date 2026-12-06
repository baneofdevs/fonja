package com.fonja.verification.service;

import com.fonja.verification.config.VerifyMeConfig;
import com.fonja.verification.dto.VerifyIdentityRequest;
import com.fonja.verification.entity.CacRegistrationType;
import com.fonja.verification.entity.IdentityDocumentType;
import com.fonja.verification.entity.ProviderCheckStatus;
import java.net.http.HttpClient;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * The narrow VerifyMe adapter: registry ID and CAC checks only. Never logs ID numbers or bodies.
 */
@Service
@EnableConfigurationProperties(VerifyMeConfig.class)
public class VerifyMeClient {

    private static final Logger log = LoggerFactory.getLogger(VerifyMeClient.class);
    private static final DateTimeFormatter ID_DATE = DateTimeFormatter.ofPattern("dd-MM-uuuu");

    private final VerifyMeConfig config;
    private final RestClient client;

    public VerifyMeClient(VerifyMeConfig config) {
        this.config = config;
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(config.getConnectTimeout()).build());
        factory.setReadTimeout(config.getReadTimeout());
        this.client =
                RestClient.builder().baseUrl(config.getBaseUrl()).requestFactory(factory).build();
    }

    public CheckResult checkIndividual(VerifyIdentityRequest request) {
        if (!config.isAvailable()) {
            return CheckResult.unavailable();
        }
        IdentityDocumentType type = request.identityType();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("firstname", request.firstName().trim());
        payload.put("lastname", request.lastName().trim());
        payload.put(
                "dob",
                type == IdentityDocumentType.VOTERS_CARD
                        ? request.dateOfBirth().toString()
                        : ID_DATE.format(request.dateOfBirth()));
        JsonNode body =
                post(
                        "/v1/verifications/identities/{type}/{number}",
                        payload,
                        type.apiPath(),
                        request.identityNumber().trim());
        if (body == null) {
            return CheckResult.unavailable();
        }
        if ("not_matched".equals(body.path("status").asString(null))) {
            return CheckResult.noMatch();
        }
        if (!"success".equalsIgnoreCase(body.path("status").asString(""))) {
            return CheckResult.unavailable();
        }
        JsonNode data = body.path("data");
        if (data.isMissingNode() || data.isNull()) {
            return CheckResult.unavailable();
        }
        String first = firstPresent(data, "firstname", "firstName");
        String last = firstPresent(data, "lastname", "lastName");
        if (first == null || last == null) {
            return CheckResult.unavailable();
        }
        boolean namesMatch =
                sameName(first, request.firstName()) && sameName(last, request.lastName());
        if (type == IdentityDocumentType.VOTERS_CARD) {
            // The documented VIN response has names but no DOB or fieldMatches.
            return namesMatch
                    ? CheckResult.matched(joinName(first, null, last))
                    : CheckResult.noMatch();
        }
        JsonNode matches = data.path("fieldMatches");
        boolean firstMatches =
                matches.path("firstname").asBoolean(false)
                        || matches.path("firsname").asBoolean(false);
        boolean allMatch =
                namesMatch
                        && firstMatches
                        && matches.path("lastname").asBoolean(false)
                        && matches.path("dob").asBoolean(false);
        return allMatch
                ? CheckResult.matched(joinName(first, data.path("middlename").asString(null), last))
                : CheckResult.noMatch();
    }

    public CheckResult checkCac(
            String registrationNumber, CacRegistrationType type, String expectedName) {
        if (!config.isAvailable()) {
            return CheckResult.unavailable();
        }
        JsonNode body =
                post(
                        "/v1/verifications/identities/cac",
                        Map.of("type", type.apiValue(), "rcNumber", registrationNumber));
        if (body == null) {
            return CheckResult.unavailable();
        }
        if ("not_matched".equals(body.path("status").asString(null))) {
            return CheckResult.noMatch();
        }
        if (!"success".equalsIgnoreCase(body.path("status").asString(""))) {
            return CheckResult.unavailable();
        }
        JsonNode data = body.path("data");
        String name = data.path("companyName").asString(null);
        String status = data.path("status").asString(null);
        if (name == null || status == null) {
            return CheckResult.unavailable();
        }
        return "ACTIVE".equalsIgnoreCase(status) && sameName(name, expectedName)
                ? CheckResult.matched(name.trim())
                : CheckResult.noMatch();
    }

    private JsonNode post(String uri, Map<String, Object> payload, Object... variables) {
        try {
            return client.post()
                    .uri(uri, variables)
                    .header("Authorization", "Bearer " + config.getSecretKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 404) {
                return noMatchBody();
            }
            log.warn("VerifyMe check unavailable (HTTP {})", status);
            return null;
        } catch (RestClientException e) {
            log.warn("VerifyMe check unavailable ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    private static JsonNode noMatchBody() {
        // A found HTTP response with an explicit failure, without exposing the requested ID.
        return tools.jackson.databind.node.JsonNodeFactory.instance
                .objectNode()
                .put("status", "not_matched");
    }

    private static String firstPresent(JsonNode data, String first, String second) {
        String value = data.path(first).asString(null);
        return value == null || value.isBlank() ? data.path(second).asString(null) : value;
    }

    private static String joinName(String first, String middle, String last) {
        return first.trim()
                + (middle == null || middle.isBlank() ? "" : " " + middle.trim())
                + " "
                + last.trim();
    }

    private static boolean sameName(String left, String right) {
        if (right == null) {
            return false;
        }
        String normalized = normalize(left);
        return !normalized.isEmpty() && normalized.equals(normalize(right));
    }

    private static String normalize(String value) {
        return value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    public record CheckResult(ProviderCheckStatus status, String verifiedName) {
        public static CheckResult matched(String name) {
            if (name == null || name.isBlank() || name.length() > 255) {
                return unavailable();
            }
            return new CheckResult(ProviderCheckStatus.MATCHED, name);
        }

        public static CheckResult noMatch() {
            return new CheckResult(ProviderCheckStatus.NOT_MATCHED, null);
        }

        public static CheckResult unavailable() {
            return new CheckResult(ProviderCheckStatus.UNAVAILABLE, null);
        }
    }
}
