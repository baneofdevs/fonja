package com.fonja.verification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fonja.common.exception.ApiException;
import com.fonja.common.response.ResponseCode;
import com.fonja.notification.event.NotificationEvent;
import com.fonja.user.entity.AuthProvider;
import com.fonja.user.entity.User;
import com.fonja.user.service.UserService;
import com.fonja.verification.dto.SubmitVerificationRequest;
import com.fonja.verification.dto.VerifyIdentityRequest;
import com.fonja.verification.entity.CacRegistrationType;
import com.fonja.verification.entity.DocType;
import com.fonja.verification.entity.IdentityDocumentType;
import com.fonja.verification.entity.ProviderCheckStatus;
import com.fonja.verification.entity.VerificationDocument;
import com.fonja.verification.entity.VerificationRequest;
import com.fonja.verification.entity.VerificationStatus;
import com.fonja.verification.entity.VerificationType;
import com.fonja.verification.repository.VerificationDocumentRepository;
import com.fonja.verification.repository.VerificationRequestRepository;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

/** Tests verification approval, fallback review, and document validation. */
@ExtendWith(MockitoExtension.class)
class VerificationServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long ADMIN_ID = 9L;
    private static final Long REQUEST_ID = 4L;

    @Mock private VerificationRequestRepository requestRepository;
    @Mock private VerificationDocumentRepository documentRepository;
    @Mock private StorageService storageService;
    @Mock private UserService userService;
    @Mock private ApplicationEventPublisher events;
    @Mock private VerifyMeClient verifyMeClient;

    private VerificationService verificationService;

    @BeforeEach
    void setUp() {
        verificationService =
                new VerificationService(
                        requestRepository,
                        documentRepository,
                        storageService,
                        userService,
                        events,
                        verifyMeClient);
    }

    private User user(Long id, boolean verified) {
        User user = new User("a@b.com", "A B", AuthProvider.GOOGLE, "sub-" + id);
        ReflectionTestUtils.setField(user, "id", id);
        if (verified) {
            user.markVerified();
        }
        return user;
    }

    private VerificationRequest pendingRequest() {
        return pendingRequest(VerificationType.INDIVIDUAL);
    }

    private VerificationRequest pendingRequest(VerificationType type) {
        VerificationRequest request =
                new VerificationRequest(
                        user(USER_ID, false),
                        type,
                        type == VerificationType.INDIVIDUAL ? null : "RC12345");
        ReflectionTestUtils.setField(request, "id", REQUEST_ID);
        return request;
    }

    private void givenRequest(VerificationRequest request) {
        lenient().when(requestRepository.findById(REQUEST_ID)).thenReturn(Optional.of(request));
        lenient()
                .when(requestRepository.findByIdForUpdate(REQUEST_ID))
                .thenReturn(Optional.of(request));
    }

    private void givenCheckRequest(VerificationRequest request) {
        when(requestRepository.findByIdForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));
    }

    private void givenNoDocuments() {
        when(documentRepository.findByVerificationRequestIdOrderByUploadedAtAsc(REQUEST_ID))
                .thenReturn(List.of());
    }

    private void givenDocuments(VerificationRequest request, DocType... types) {
        when(documentRepository.findByVerificationRequestIdOrderByUploadedAtAsc(REQUEST_ID))
                .thenReturn(
                        java.util.Arrays.stream(types)
                                .map(type -> new VerificationDocument(request, type, "stored.pdf"))
                                .toList());
    }

    private static MultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, null, content);
    }

    private static byte[] pngBytes() {
        byte[] header = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] out = new byte[64];
        System.arraycopy(header, 0, out, 0, header.length);
        return out;
    }

    // --- Upload validation -----------------------------------------------------------

    @Test
    void storesARealImage() {
        VerificationRequest request = pendingRequest();
        givenRequest(request);
        givenNoDocuments();
        when(storageService.store(any(), any())).thenReturn("2026/08/19/abc.png");

        verificationService.uploadDocument(
                USER_ID, REQUEST_ID, DocType.GOVERNMENT_ID, file("id.png", pngBytes()));

        verify(documentRepository).save(any(VerificationDocument.class));
    }

    /** The exact file that got through before validation existed. */
    @Test
    void rejectsATextFileDisguisedAsAnImage() {
        givenRequest(pendingRequest());

        assertThatThrownBy(
                        () ->
                                verificationService.uploadDocument(
                                        USER_ID,
                                        REQUEST_ID,
                                        DocType.GOVERNMENT_ID,
                                        file(
                                                "id.png",
                                                "fake government id"
                                                        .getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.VALIDATION_ERROR);

        verify(storageService, never()).store(any(), any());
        verify(documentRepository, never()).save(any());
    }

    /** The stored name comes from the detected format, never from what the client called it. */
    @Test
    void storedExtensionFollowsTheContentNotTheFilename() {
        givenRequest(pendingRequest());
        givenNoDocuments();
        when(storageService.store(any(), any())).thenReturn("2026/08/19/abc.pdf");

        verificationService.uploadDocument(
                USER_ID,
                REQUEST_ID,
                DocType.BUSINESS_REG_CERT,
                file("certificate.png", "%PDF-1.7 body".getBytes(StandardCharsets.UTF_8)));

        verify(storageService).store(eq("document.pdf"), any());
    }

    @Test
    void rejectsAnEmptyUpload() {
        assertThatThrownBy(
                        () ->
                                verificationService.uploadDocument(
                                        USER_ID,
                                        REQUEST_ID,
                                        DocType.GOVERNMENT_ID,
                                        file("id.png", new byte[0])))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.VALIDATION_ERROR);
    }

    @Test
    void cannotUploadToAnAlreadyReviewedRequest() {
        VerificationRequest request = pendingRequest();
        request.approve(user(ADMIN_ID, false), "A B");
        givenRequest(request);

        assertThatThrownBy(
                        () ->
                                verificationService.uploadDocument(
                                        USER_ID,
                                        REQUEST_ID,
                                        DocType.GOVERNMENT_ID,
                                        file("id.png", pngBytes())))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.CONFLICT);
    }

    @Test
    void olderApprovedRequestCanAddMissingEvidenceBeforeNameBackfill() {
        VerificationRequest request = pendingRequest();
        request.approve(user(ADMIN_ID, false), "A B");
        ReflectionTestUtils.setField(request, "verifiedPayoutName", null);
        givenRequest(request);
        givenNoDocuments();
        when(storageService.store(any(), any())).thenReturn("stored.png");

        verificationService.uploadDocument(
                USER_ID, REQUEST_ID, DocType.GOVERNMENT_ID, file("id.png", pngBytes()));

        verify(documentRepository).save(any(VerificationDocument.class));
    }

    /** Someone else's request answers 404, not 403 — a 403 would confirm it exists. */
    @Test
    void cannotUploadToSomeoneElsesRequest() {
        givenRequest(pendingRequest());

        assertThatThrownBy(
                        () ->
                                verificationService.uploadDocument(
                                        OTHER_USER_ID,
                                        REQUEST_ID,
                                        DocType.GOVERNMENT_ID,
                                        file("id.png", pngBytes())))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.NOT_FOUND);
    }

    // --- Submission rules ------------------------------------------------------------

    @Test
    void anAlreadyVerifiedUserCannotSubmitAgain() {
        when(userService.requireById(USER_ID)).thenReturn(user(USER_ID, true));

        assertThatThrownBy(
                        () ->
                                verificationService.submit(
                                        USER_ID,
                                        new SubmitVerificationRequest(
                                                VerificationType.INDIVIDUAL, null)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.CONFLICT);
    }

    @Test
    void businessVerificationRequiresARegistrationNumber() {
        when(userService.requireById(USER_ID)).thenReturn(user(USER_ID, false));
        when(requestRepository.findByUserIdAndStatus(USER_ID, VerificationStatus.PENDING))
                .thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                verificationService.submit(
                                        USER_ID,
                                        new SubmitVerificationRequest(
                                                VerificationType.BUSINESS, "  ")))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.VALIDATION_ERROR);
    }

    /** A registration number means nothing for an individual, so it is dropped rather than kept. */
    @Test
    void individualVerificationDiscardsAnyRegistrationNumber() {
        when(userService.requireById(USER_ID)).thenReturn(user(USER_ID, false));
        when(requestRepository.findByUserIdAndStatus(USER_ID, VerificationStatus.PENDING))
                .thenReturn(Optional.empty());
        when(requestRepository.save(any()))
                .thenAnswer(invocation -> invocation.getArgument(0, VerificationRequest.class));

        var response =
                verificationService.submit(
                        USER_ID,
                        new SubmitVerificationRequest(VerificationType.INDIVIDUAL, "RC12345"));

        assertThat(response.registrationNumber()).isNull();
    }

    // --- Review ----------------------------------------------------------------------

    @Test
    void approvalPromotesTheUserToAVerifiedCreator() {
        VerificationRequest request = pendingRequest();
        givenRequest(request);
        givenDocuments(request, DocType.GOVERNMENT_ID, DocType.MEDICAL_BILL);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));

        verificationService.approve(ADMIN_ID, REQUEST_ID, "A B");

        assertThat(request.getStatus()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(request.getVerifiedPayoutName()).isEqualTo("A B");
        assertThat(request.getPayoutNameReviewedAt()).isNotNull();
        verify(userService).markVerified(USER_ID);
    }

    @Test
    void approvalEmailsTheApplicant() {
        VerificationRequest request = pendingRequest();
        givenRequest(request);
        givenDocuments(request, DocType.GOVERNMENT_ID, DocType.TUITION_LETTER);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));

        verificationService.approve(ADMIN_ID, REQUEST_ID, "A B");

        NotificationEvent.VerificationReviewed event = capturePublished();
        assertThat(event.approved()).isTrue();
        assertThat(event.recipient().userId()).isEqualTo(USER_ID);
        assertThat(event.recipient().email()).isEqualTo("a@b.com");
    }

    @Test
    void manualApprovalRequiresOnlyGovernmentId() {
        VerificationRequest request = pendingRequest();
        givenRequest(request);
        givenNoDocuments();

        assertThatThrownBy(() -> verificationService.approve(ADMIN_ID, REQUEST_ID, "A B"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("government ID");
        verify(userService, never()).markVerified(any());

        givenDocuments(request, DocType.GOVERNMENT_ID);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));
        verificationService.approve(ADMIN_ID, REQUEST_ID, "A B");
        verify(userService).markVerified(USER_ID);
    }

    @Test
    void businessManualApprovalRequiresOnlyRegistrationCertificate() {
        VerificationRequest request = pendingRequest(VerificationType.BUSINESS);
        givenRequest(request);
        givenDocuments(request, DocType.EVIDENCE_OTHER);

        assertThatThrownBy(() -> verificationService.approve(ADMIN_ID, REQUEST_ID, "A B"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("registration certificate");

        givenDocuments(request, DocType.BUSINESS_REG_CERT);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));
        verificationService.approve(ADMIN_ID, REQUEST_ID, "A B");
        verify(userService).markVerified(USER_ID);
    }

    @Test
    void matchedNinAutomaticallyApprovesWithoutDocuments() {
        VerificationRequest request = pendingRequest();
        givenCheckRequest(request);
        givenNoDocuments();
        VerifyIdentityRequest check =
                new VerifyIdentityRequest(
                        IdentityDocumentType.NIN,
                        "10000000001",
                        "John",
                        "Doe",
                        LocalDate.of(1990, 1, 1),
                        null,
                        null);
        when(verifyMeClient.checkIndividual(check))
                .thenReturn(VerifyMeClient.CheckResult.matched("John Doe"));

        var response = verificationService.checkIdentity(USER_ID, REQUEST_ID, check);

        assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(response.providerCheckStatus()).isEqualTo(ProviderCheckStatus.MATCHED);
        assertThat(response.verifiedPayoutName()).isEqualTo("John Doe");
        verify(userService).markVerified(USER_ID);
        assertThat(capturePublished().approved()).isTrue();
    }

    @Test
    void mismatchedIdStaysPendingForRetryOrReview() {
        VerificationRequest request = pendingRequest();
        givenCheckRequest(request);
        givenNoDocuments();
        VerifyIdentityRequest check =
                new VerifyIdentityRequest(
                        IdentityDocumentType.DRIVERS_LICENSE,
                        "ABC123456",
                        "John",
                        "Doe",
                        LocalDate.of(1990, 1, 1),
                        null,
                        null);
        when(verifyMeClient.checkIndividual(check))
                .thenReturn(VerifyMeClient.CheckResult.noMatch());

        var response = verificationService.checkIdentity(USER_ID, REQUEST_ID, check);

        assertThat(response.status()).isEqualTo(VerificationStatus.PENDING);
        assertThat(response.providerCheckStatus()).isEqualTo(ProviderCheckStatus.NOT_MATCHED);
        verify(userService, never()).markVerified(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void unavailableProviderLeavesRequestPending() {
        VerificationRequest request = pendingRequest(VerificationType.NGO);
        givenCheckRequest(request);
        givenNoDocuments();
        when(verifyMeClient.checkCac(
                        "RC12345", CacRegistrationType.INCORPORATED_TRUSTEE, "Hope Foundation"))
                .thenReturn(VerifyMeClient.CheckResult.unavailable());

        var response =
                verificationService.checkIdentity(
                        USER_ID,
                        REQUEST_ID,
                        new VerifyIdentityRequest(
                                null, null, null, null, null, null, "Hope Foundation"));

        assertThat(response.status()).isEqualTo(VerificationStatus.PENDING);
        assertThat(response.providerCheckStatus()).isEqualTo(ProviderCheckStatus.UNAVAILABLE);
        assertThat(response.providerCheckAttempts()).isZero();
        verify(userService, never()).markVerified(any());
    }

    @Test
    void repeatedFailedMatchesStopBeforeAnotherProviderCall() {
        VerificationRequest request = pendingRequest();
        givenCheckRequest(request);
        givenNoDocuments();
        VerifyIdentityRequest check =
                new VerifyIdentityRequest(
                        IdentityDocumentType.NIN,
                        "10000000001",
                        "John",
                        "Doe",
                        LocalDate.of(1990, 1, 1),
                        null,
                        null);
        when(verifyMeClient.checkIndividual(check))
                .thenReturn(VerifyMeClient.CheckResult.noMatch());

        for (int attempt = 0; attempt < 5; attempt++) {
            verificationService.checkIdentity(USER_ID, REQUEST_ID, check);
        }

        assertThatThrownBy(() -> verificationService.checkIdentity(USER_ID, REQUEST_ID, check))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.CONFLICT);
        assertThat(request.getProviderCheckAttempts()).isEqualTo(5);
        verify(verifyMeClient, times(5)).checkIndividual(check);
    }

    @Test
    void activeCacMatchAutomaticallyApprovesBusiness() {
        VerificationRequest request = pendingRequest(VerificationType.BUSINESS);
        givenCheckRequest(request);
        givenNoDocuments();
        when(verifyMeClient.checkCac(
                        "RC12345", CacRegistrationType.LIMITED_COMPANY, "Acme Limited"))
                .thenReturn(VerifyMeClient.CheckResult.matched("ACME LIMITED"));

        var response =
                verificationService.checkIdentity(
                        USER_ID,
                        REQUEST_ID,
                        new VerifyIdentityRequest(
                                null,
                                null,
                                null,
                                null,
                                null,
                                CacRegistrationType.LIMITED_COMPANY,
                                "Acme Limited"));

        assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(response.verifiedPayoutName()).isEqualTo("ACME LIMITED");
        verify(userService).markVerified(USER_ID);
    }

    @Test
    void rejectionEmailsTheApplicantWithTheReason() {
        VerificationRequest request = pendingRequest();
        givenRequest(request);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));

        verificationService.reject(ADMIN_ID, REQUEST_ID, "Blurry photo");

        NotificationEvent.VerificationReviewed event = capturePublished();
        assertThat(event.approved()).isFalse();
        assertThat(event.reason()).isEqualTo("Blurry photo");
    }

    @Test
    void adminCanBackfillTheVerifiedNameOnAnOlderApproval() {
        VerificationRequest request = pendingRequest();
        request.approve(user(ADMIN_ID, false), "Previous Name");
        givenRequest(request);
        givenDocuments(request, DocType.GOVERNMENT_ID, DocType.MEDICAL_BILL);
        when(userService.requireById(ADMIN_ID)).thenReturn(user(ADMIN_ID, false));

        var response =
                verificationService.correctPayoutName(ADMIN_ID, REQUEST_ID, "  Correct Name  ");

        assertThat(response.verifiedPayoutName()).isEqualTo("Correct Name");
        verify(userService, never()).markVerified(any());
    }

    @Test
    void pendingRequestCannotReceiveAVerifiedPayoutName() {
        givenRequest(pendingRequest());

        assertThatThrownBy(() -> verificationService.correctPayoutName(ADMIN_ID, REQUEST_ID, "A B"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.CONFLICT);
    }

    @Test
    void olderApprovalCannotGainPayoutAccessWithoutTheRequiredEvidence() {
        VerificationRequest request = pendingRequest();
        request.approve(user(ADMIN_ID, false), "A B");
        ReflectionTestUtils.setField(request, "verifiedPayoutName", null);
        givenRequest(request);
        givenNoDocuments();

        assertThatThrownBy(() -> verificationService.correctPayoutName(ADMIN_ID, REQUEST_ID, "A B"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("government ID");
    }

    @Test
    void payoutNameComesOnlyFromAnApprovedRequest() {
        VerificationRequest approved = pendingRequest();
        approved.approve(user(ADMIN_ID, false), "A B");
        when(requestRepository.findFirstByUserIdAndStatusOrderByReviewedAtDesc(
                        USER_ID, VerificationStatus.APPROVED))
                .thenReturn(Optional.of(approved));

        assertThat(verificationService.verifiedPayoutName(USER_ID)).contains("A B");
    }

    @Test
    void blankPayoutNameCannotApproveARequest() {
        assertThatThrownBy(() -> verificationService.approve(ADMIN_ID, REQUEST_ID, "   "))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.VALIDATION_ERROR);
        verify(userService, never()).markVerified(any());
    }

    private NotificationEvent.VerificationReviewed capturePublished() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(captor.capture());
        return (NotificationEvent.VerificationReviewed) captor.getValue();
    }

    @Test
    void anAlreadyDecidedRequestCannotBeReviewedTwice() {
        VerificationRequest request = pendingRequest();
        request.reject(user(ADMIN_ID, false), "Blurry photo");
        givenRequest(request);

        assertThatThrownBy(() -> verificationService.approve(ADMIN_ID, REQUEST_ID, "A B"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getResponseCode())
                .isEqualTo(ResponseCode.CONFLICT);
    }
}
