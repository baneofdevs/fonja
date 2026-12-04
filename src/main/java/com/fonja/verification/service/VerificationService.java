package com.fonja.verification.service;

import com.fonja.common.exception.ApiException;
import com.fonja.notification.event.NotificationEvent;
import com.fonja.notification.event.Recipient;
import com.fonja.user.entity.User;
import com.fonja.user.service.UserService;
import com.fonja.verification.dto.SubmitVerificationRequest;
import com.fonja.verification.dto.VerificationRequestResponse;
import com.fonja.verification.dto.VerifyIdentityRequest;
import com.fonja.verification.entity.*;
import com.fonja.verification.repository.VerificationDocumentRepository;
import com.fonja.verification.repository.VerificationRequestRepository;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** Creator verification grants the permanent verified status and CREATOR role. */
@Service
public class VerificationService {

    private static final Logger log = LoggerFactory.getLogger(VerificationService.class);
    private static final int MAX_PROVIDER_MATCH_ATTEMPTS = 5;

    private final VerificationRequestRepository requestRepository;
    private final VerificationDocumentRepository documentRepository;
    private final StorageService storageService;
    private final UserService userService;
    private final ApplicationEventPublisher events;
    private final VerifyMeClient verifyMeClient;

    public VerificationService(
            VerificationRequestRepository requestRepository,
            VerificationDocumentRepository documentRepository,
            StorageService storageService,
            UserService userService,
            ApplicationEventPublisher events,
            VerifyMeClient verifyMeClient) {
        this.requestRepository = requestRepository;
        this.documentRepository = documentRepository;
        this.storageService = storageService;
        this.userService = userService;
        this.events = events;
        this.verifyMeClient = verifyMeClient;
    }

    @Transactional
    public VerificationRequestResponse submit(Long userId, SubmitVerificationRequest command) {
        User user = userService.requireById(userId);

        if (user.isVerified()) {
            throw ApiException.conflict("You are already verified");
        }
        requestRepository
                .findByUserIdAndStatus(userId, VerificationStatus.PENDING)
                .ifPresent(
                        existing -> {
                            throw ApiException.conflict(
                                    "Verification request "
                                            + existing.getId()
                                            + " is already awaiting review");
                        });

        String registrationNumber = normaliseRegistrationNumber(command);
        VerificationRequest request =
                requestRepository.save(
                        new VerificationRequest(user, command.type(), registrationNumber));

        log.info("Verification request id={} submitted by user id={}", request.getId(), userId);
        return VerificationRequestResponse.from(request, List.of());
    }

    /** Individuals do not store a business registration number. */
    private String normaliseRegistrationNumber(SubmitVerificationRequest command) {
        boolean requiresRegistration =
                command.type() == VerificationType.BUSINESS
                        || command.type() == VerificationType.NGO;
        String value = command.registrationNumber();

        if (requiresRegistration) {
            if (value == null || value.isBlank()) {
                throw ApiException.badRequest(
                        "registrationNumber is required for " + command.type() + " verification");
            }
            return value.trim();
        }
        return null;
    }

    /** A single registry check can approve a creator without uploaded documents. */
    @Transactional
    public VerificationRequestResponse checkIdentity(
            Long userId, Long requestId, VerifyIdentityRequest command) {
        VerificationRequest request = requireOwnedRequestForUpdate(userId, requestId);
        if (!request.isPending()) {
            throw ApiException.conflict(
                    "Verification request " + requestId + " is already reviewed");
        }
        if (request.getProviderCheckAttempts() >= MAX_PROVIDER_MATCH_ATTEMPTS) {
            throw ApiException.conflict(
                    "Identity check attempts exhausted; upload a document for manual review");
        }
        VerifyMeClient.CheckResult result =
                switch (request.getType()) {
                    case INDIVIDUAL -> verifyIndividual(command);
                    case BUSINESS, NGO -> verifyOrganization(request, command);
                };
        request.recordProviderCheck(result.status());
        if (result.status() == ProviderCheckStatus.MATCHED) {
            request.approveAutomatically(result.verifiedName());
            userService.markVerified(userId);
            events.publishEvent(
                    new NotificationEvent.VerificationReviewed(
                            Recipient.of(request.getUser()), true, null));
        }
        log.info("Verification request id={} provider check result={}", requestId, result.status());
        return toResponse(request);
    }

    private VerifyMeClient.CheckResult verifyIndividual(VerifyIdentityRequest command) {
        if (command == null || command.identityType() == null) {
            throw ApiException.badRequest("identityType is required for individual verification");
        }
        String number = command.identityNumber();
        if (number == null || !number.matches("[A-Za-z0-9-]{5,40}")) {
            throw ApiException.badRequest("A valid identityNumber is required");
        }
        if (command.identityType() == IdentityDocumentType.NIN && !number.matches("[0-9]{11}")) {
            throw ApiException.badRequest("NIN must contain 11 digits");
        }
        requireLegalName(command.firstName(), "firstName");
        requireLegalName(command.lastName(), "lastName");
        if (command.dateOfBirth() == null
                || !command.dateOfBirth().isBefore(java.time.LocalDate.now())) {
            throw ApiException.badRequest("A past dateOfBirth is required");
        }
        return verifyMeClient.checkIndividual(command);
    }

    private VerifyMeClient.CheckResult verifyOrganization(
            VerificationRequest request, VerifyIdentityRequest command) {
        if (command == null) {
            throw ApiException.badRequest("CAC details are required");
        }
        String name = requireLegalName(command.registeredName(), "registeredName");
        CacRegistrationType type =
                request.getType() == VerificationType.NGO
                        ? CacRegistrationType.INCORPORATED_TRUSTEE
                        : command.cacType();
        if (type == null
                || type == CacRegistrationType.INCORPORATED_TRUSTEE
                        && request.getType() != VerificationType.NGO) {
            throw ApiException.badRequest(
                    "cacType must be LIMITED_COMPANY or BUSINESS_NAME for a business");
        }
        String number = request.getRegistrationNumber();
        if (number == null || !number.matches("[A-Za-z0-9/-]{3,40}")) {
            throw ApiException.badRequest("A valid registrationNumber is required");
        }
        return verifyMeClient.checkCac(number, type, name);
    }

    private static String requireLegalName(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 255) {
            throw ApiException.badRequest(
                    field + " is required and must be at most 255 characters");
        }
        return value.trim();
    }

    @Transactional
    public VerificationRequestResponse uploadDocument(
            Long userId, Long requestId, DocType docType, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("A document file is required");
        }

        VerificationRequest request = requireOwnedRequest(userId, requestId);
        boolean missingLegacyEvidence =
                request.getStatus() == VerificationStatus.APPROVED
                        && request.getVerifiedPayoutName() == null;
        if (!request.isPending() && !missingLegacyEvidence) {
            throw ApiException.conflict(
                    "Verification request " + requestId + " has already been reviewed");
        }

        DocumentFormat format = requireSupportedFormat(file);

        String fileReference;
        try (var content = file.getInputStream()) {
            // Named from the detected format, not from the client's filename, so the stored
            // extension can never disagree with the bytes behind it.
            fileReference = storageService.store("document." + format.getExtension(), content);
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the uploaded file");
        }

        documentRepository.save(new VerificationDocument(request, docType, fileReference));

        return toResponse(request);
    }

    /** Detects format from file bytes, not the supplied filename. */
    private DocumentFormat requireSupportedFormat(MultipartFile file) {
        byte[] header = new byte[DocumentFormat.HEADER_BYTES];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(header, 0, header.length);
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the uploaded file");
        }

        return DocumentFormat.detect(Arrays.copyOf(header, Math.max(read, 0)))
                .orElseThrow(
                        () ->
                                ApiException.badRequest(
                                        "Unsupported document format. Upload a "
                                                + DocumentFormat.supportedList()
                                                + "."));
    }

    @Transactional(readOnly = true)
    public VerificationRequestResponse getLatestForUser(Long userId) {
        VerificationRequest request =
                requestRepository
                        .findFirstByUserIdOrderBySubmittedAtDesc(userId)
                        .orElseThrow(() -> ApiException.notFound("No verification request found"));
        return toResponse(request);
    }

    @Transactional(readOnly = true)
    public Page<VerificationRequestResponse> reviewQueue(
            VerificationStatus status, Pageable pageable) {
        return requestRepository
                .findByStatusOrderBySubmittedAtAsc(status, pageable)
                .map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public VerificationRequestResponse getById(Long requestId) {
        return toResponse(requireRequest(requestId));
    }

    /** Approval and creator promotion share one transaction. */
    @Transactional
    public VerificationRequestResponse approve(
            Long adminUserId, Long requestId, String payoutName) {
        String approvedName = requirePayoutName(payoutName);
        VerificationRequest request = requireRequestForUpdate(requestId);
        if (!request.isPending()) {
            throw ApiException.conflict(
                    "Verification request " + requestId + " is already " + request.getStatus());
        }
        requireApprovalDocuments(request);
        User admin = userService.requireById(adminUserId);

        transition(() -> request.approve(admin, approvedName));
        userService.markVerified(request.getUser().getId());
        events.publishEvent(
                new NotificationEvent.VerificationReviewed(
                        Recipient.of(request.getUser()), true, null));

        log.info("Verification request id={} approved by admin id={}", requestId, adminUserId);
        return toResponse(request);
    }

    @Transactional
    public VerificationRequestResponse correctPayoutName(
            Long adminUserId, Long requestId, String payoutName) {
        String correctedName = requirePayoutName(payoutName);
        VerificationRequest request = requireRequestForUpdate(requestId);
        if (request.getStatus() != VerificationStatus.APPROVED) {
            throw ApiException.conflict(
                    "Only approved requests can receive a verified payout name");
        }
        requireApprovalDocuments(request);
        User admin = userService.requireById(adminUserId);
        transition(() -> request.correctPayoutName(admin, correctedName));
        log.info(
                "Verified payout name corrected for request id={} by admin id={}",
                requestId,
                adminUserId);
        return toResponse(request);
    }

    /** Empty for historical approvals that have not had their account holder name reviewed yet. */
    @Transactional(readOnly = true)
    public Optional<String> verifiedPayoutName(Long userId) {
        return requestRepository
                .findFirstByUserIdAndStatusOrderByReviewedAtDesc(
                        userId, VerificationStatus.APPROVED)
                .map(VerificationRequest::getVerifiedPayoutName)
                .filter(name -> !name.isBlank());
    }

    private static String requirePayoutName(String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("verifiedPayoutName is required");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 255) {
            throw ApiException.badRequest("verifiedPayoutName must be at most 255 characters");
        }
        return trimmed;
    }

    /** Manual review requires only the basic identity or CAC registration document. */
    private void requireApprovalDocuments(VerificationRequest request) {
        Set<DocType> uploaded = EnumSet.noneOf(DocType.class);
        documentRepository.findByVerificationRequestIdOrderByUploadedAtAsc(request.getId()).stream()
                .map(VerificationDocument::getDocType)
                .forEach(uploaded::add);

        switch (request.getType()) {
            case INDIVIDUAL -> {
                if (!uploaded.contains(DocType.GOVERNMENT_ID)) {
                    throw ApiException.conflict("A government ID is required before approval");
                }
            }
            case BUSINESS, NGO -> {
                if (!uploaded.contains(DocType.BUSINESS_REG_CERT)) {
                    throw ApiException.conflict(
                            "A registration certificate is required before approval");
                }
            }
        }
    }

    @Transactional
    public VerificationRequestResponse reject(Long adminUserId, Long requestId, String reason) {
        VerificationRequest request = requireRequestForUpdate(requestId);
        User admin = userService.requireById(adminUserId);

        transition(() -> request.reject(admin, reason));
        events.publishEvent(
                new NotificationEvent.VerificationReviewed(
                        Recipient.of(request.getUser()), false, reason));

        log.info("Verification request id={} rejected by admin id={}", requestId, adminUserId);
        return toResponse(request);
    }

    /** Streams a stored document to an admin reviewer. */
    @Transactional(readOnly = true)
    public StoredDocument download(Long documentId) {
        VerificationDocument document =
                documentRepository
                        .findById(documentId)
                        .orElseThrow(
                                () ->
                                        ApiException.notFound(
                                                "Document " + documentId + " not found"));
        return new StoredDocument(
                document.getDocType(), storageService.retrieve(document.getFileReference()));
    }

    /** Maps an invalid review transition to an API conflict. */
    private void transition(Runnable transition) {
        try {
            transition.run();
        } catch (IllegalStateException e) {
            throw ApiException.conflict(e.getMessage());
        }
    }

    private VerificationRequest requireRequest(Long requestId) {
        return requestRepository
                .findById(requestId)
                .orElseThrow(
                        () ->
                                ApiException.notFound(
                                        "Verification request " + requestId + " not found"));
    }

    private VerificationRequest requireRequestForUpdate(Long requestId) {
        return requestRepository
                .findByIdForUpdate(requestId)
                .orElseThrow(
                        () ->
                                ApiException.notFound(
                                        "Verification request " + requestId + " not found"));
    }

    private VerificationRequest requireOwnedRequest(Long userId, Long requestId) {
        VerificationRequest request = requireRequest(requestId);
        if (!request.getUser().getId().equals(userId)) {
            // Same response as a missing request: telling a caller that someone
            // else's request exists is itself a leak.
            throw ApiException.notFound("Verification request " + requestId + " not found");
        }
        return request;
    }

    private VerificationRequest requireOwnedRequestForUpdate(Long userId, Long requestId) {
        VerificationRequest request = requireRequestForUpdate(requestId);
        if (!request.getUser().getId().equals(userId)) {
            throw ApiException.notFound("Verification request " + requestId + " not found");
        }
        return request;
    }

    private VerificationRequestResponse toResponse(VerificationRequest request) {
        return VerificationRequestResponse.from(
                request,
                documentRepository.findByVerificationRequestIdOrderByUploadedAtAsc(
                        request.getId()));
    }

    /** A document's bytes plus the type an admin needs to interpret them. */
    public record StoredDocument(DocType docType, java.io.InputStream content) {}
}
