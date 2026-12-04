package com.fonja.verification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fonja.verification.config.VerifyMeConfig;
import com.fonja.verification.dto.VerifyIdentityRequest;
import com.fonja.verification.entity.CacRegistrationType;
import com.fonja.verification.entity.IdentityDocumentType;
import com.fonja.verification.entity.ProviderCheckStatus;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class VerifyMeClientTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void ninMatchRequiresAllThreeRegistryMatchFlags() throws IOException {
        AtomicReference<String> requestPath = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        VerifyMeClient client =
                clientReturning(
                        201,
                        """
                        {"status":"success","data":{"firstname":"JOHN","lastname":"DOE",
                        "fieldMatches":{"firstname":true,"lastname":true,"dob":false}}}
                        """,
                        requestPath,
                        authorization);

        var result =
                client.checkIndividual(
                        new VerifyIdentityRequest(
                                IdentityDocumentType.NIN,
                                "10000000001",
                                "John",
                                "Doe",
                                LocalDate.of(1990, 1, 1),
                                null,
                                null));

        assertThat(result.status()).isEqualTo(ProviderCheckStatus.NOT_MATCHED);
        assertThat(requestPath.get()).isEqualTo("/v1/verifications/identities/nin/10000000001");
        assertThat(authorization.get()).isEqualTo("Bearer test-secret");
    }

    @Test
    void matchingNinReturnsRegistryName() throws IOException {
        VerifyMeClient client =
                clientReturning(
                        201,
                        """
                        {"status":"success","data":{"firstname":"JOHN","middlename":"JAMES",
                        "lastname":"DOE","fieldMatches":{"firstname":true,"lastname":true,"dob":true}}}
                        """,
                        new AtomicReference<>(),
                        new AtomicReference<>());

        var result =
                client.checkIndividual(
                        new VerifyIdentityRequest(
                                IdentityDocumentType.NIN,
                                "10000000001",
                                "John",
                                "Doe",
                                LocalDate.of(1990, 1, 1),
                                null,
                                null));

        assertThat(result.status()).isEqualTo(ProviderCheckStatus.MATCHED);
        assertThat(result.verifiedName()).isEqualTo("JOHN JAMES DOE");
    }

    @Test
    void activeCacMustHaveTheSubmittedRegisteredName() throws IOException {
        VerifyMeClient client =
                clientReturning(
                        200,
                        """
                        {"status":"success","data":{"companyName":"OTHER LIMITED","status":"ACTIVE"}}
                        """,
                        new AtomicReference<>(),
                        new AtomicReference<>());

        var result =
                client.checkCac("RC12345", CacRegistrationType.LIMITED_COMPANY, "ACME LIMITED");

        assertThat(result.status()).isEqualTo(ProviderCheckStatus.NOT_MATCHED);
    }

    @Test
    void activeCacWithMatchingNameReturnsLegalName() throws IOException {
        VerifyMeClient client =
                clientReturning(
                        200,
                        """
                        {"status":"success","data":{"companyName":"ACME LIMITED","status":"ACTIVE"}}
                        """,
                        new AtomicReference<>(),
                        new AtomicReference<>());

        var result =
                client.checkCac("RC12345", CacRegistrationType.LIMITED_COMPANY, "Acme Limited");

        assertThat(result.status()).isEqualTo(ProviderCheckStatus.MATCHED);
        assertThat(result.verifiedName()).isEqualTo("ACME LIMITED");
    }

    @Test
    void notFoundIsMismatchButServerErrorIsUnavailable() throws IOException {
        VerifyMeClient client =
                clientReturning(404, "{}", new AtomicReference<>(), new AtomicReference<>());
        assertThat(client.checkCac("RC12345", CacRegistrationType.BUSINESS_NAME, "Acme").status())
                .isEqualTo(ProviderCheckStatus.NOT_MATCHED);
        server.stop(0);
        server = null;

        client = clientReturning(503, "{}", new AtomicReference<>(), new AtomicReference<>());
        assertThat(client.checkCac("RC12345", CacRegistrationType.BUSINESS_NAME, "Acme").status())
                .isEqualTo(ProviderCheckStatus.UNAVAILABLE);
    }

    private VerifyMeClient clientReturning(
            int status,
            String response,
            AtomicReference<String> requestPath,
            AtomicReference<String> authorization)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    requestPath.set(exchange.getRequestURI().getPath());
                    authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
        server.start();
        VerifyMeConfig config = new VerifyMeConfig();
        config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        config.setSecretKey("test-secret");
        return new VerifyMeClient(config);
    }
}
