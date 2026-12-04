package com.fonja.campaign.service;

import com.fonja.campaign.dto.CampaignFeedSort;
import com.fonja.campaign.dto.CampaignResponse;
import com.fonja.campaign.dto.CategoryRef;
import com.fonja.campaign.dto.CreateCampaignRequest;
import com.fonja.campaign.dto.UpdateCampaignRequest;
import com.fonja.campaign.entity.Campaign;
import com.fonja.campaign.entity.CampaignImage;
import com.fonja.campaign.entity.CampaignLifecycleState;
import com.fonja.campaign.entity.Category;
import com.fonja.campaign.entity.IllegalCampaignStateException;
import com.fonja.campaign.repository.CampaignImageRepository;
import com.fonja.campaign.repository.CampaignRepository;
import com.fonja.common.exception.ApiException;
import com.fonja.donation.dto.CampaignFunding;
import com.fonja.donation.entity.DonationStatus;
import com.fonja.donation.repository.DonationRepository;
import com.fonja.notification.event.NotificationEvent;
import com.fonja.notification.event.Recipient;
import com.fonja.user.dto.UserResponse;
import com.fonja.user.entity.User;
import com.fonja.user.service.UserService;
import com.fonja.verification.entity.VerificationStatus;
import com.fonja.verification.repository.VerificationRequestRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CampaignService {

    private static final Logger log = LoggerFactory.getLogger(CampaignService.class);

    private final CampaignRepository campaignRepository;
    private final CampaignImageRepository campaignImageRepository;
    private final VerificationRequestRepository verificationRequestRepository;
    private final DonationRepository donationRepository;
    private final UserService userService;
    private final CategoryService categoryService;
    private final ApplicationEventPublisher events;

    public CampaignService(
            CampaignRepository campaignRepository,
            CampaignImageRepository campaignImageRepository,
            VerificationRequestRepository verificationRequestRepository,
            DonationRepository donationRepository,
            UserService userService,
            CategoryService categoryService,
            ApplicationEventPublisher events) {
        this.campaignRepository = campaignRepository;
        this.campaignImageRepository = campaignImageRepository;
        this.verificationRequestRepository = verificationRequestRepository;
        this.donationRepository = donationRepository;
        this.userService = userService;
        this.categoryService = categoryService;
        this.events = events;
    }

    // Creates a new draft campaign for the given user.
    @Transactional
    public CampaignResponse createCampaign(Long userId, CreateCampaignRequest request) {
        User creator = userService.requireById(userId);
        Category category = categoryService.requireAssignable(request.category());

        Campaign campaign =
                new Campaign(
                        creator,
                        request.title(),
                        request.story(),
                        category,
                        categoryNoteFor(category, request.categoryNote()),
                        request.beneficiaryType(),
                        request.country(),
                        request.location(),
                        request.goalAmount(),
                        request.currency(),
                        request.autoAdjustGoal(),
                        request.coverMediaPath(),
                        request.deadline());

        Campaign saved = campaignRepository.save(campaign);
        log.info("Campaign id={} created by user id={}", saved.getId(), userId);
        return toResponse(saved);
    }

    // Lists a user's own campaigns, newest first. Cancelled (soft-deleted) campaigns are excluded.
    @Transactional(readOnly = true)
    public Page<CampaignResponse> getCampaignsForUser(Long userId, Pageable pageable) {
        return toResponsePage(
                campaignRepository.findByCreatorIdAndLifecycleStateNotOrderByCreatedAtDesc(
                        userId, CampaignLifecycleState.CANCELLED, pageable));
    }

    /** All visible campaigns and new campaigns in adjacent Nigeria-calendar windows. */
    @Transactional(readOnly = true)
    public DashboardCounts dashboardCounts(
            Long userId, Instant currentStart, Instant previousStart, Instant now) {
        return new DashboardCounts(
                campaignRepository.countByCreatorIdAndLifecycleStateNot(
                        userId, CampaignLifecycleState.CANCELLED),
                campaignRepository
                        .countByCreatorIdAndLifecycleStateNotAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                                userId, CampaignLifecycleState.CANCELLED, currentStart, now),
                campaignRepository
                        .countByCreatorIdAndLifecycleStateNotAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                                userId,
                                CampaignLifecycleState.CANCELLED,
                                previousStart,
                                currentStart));
    }

    public record DashboardCounts(long total, long current, long previous) {}

    /** Public feed of active campaigns; null category or query means no filter. */
    @Transactional(readOnly = true)
    public Page<CampaignResponse> publicFeed(
            String category, String q, CampaignFeedSort sort, Pageable pageable) {
        category = (category == null || category.isBlank()) ? null : category.trim().toLowerCase();
        String query = (q == null || q.isBlank()) ? null : q.trim();
        CampaignLifecycleState state = CampaignLifecycleState.ACTIVE;

        Page<Campaign> page =
                switch (sort) {
                    case NEWEST ->
                            campaignRepository.findPublicFeed(
                                    state,
                                    category,
                                    query,
                                    withSort(
                                            pageable,
                                            Sort.by(
                                                    Sort.Order.desc("approvedAt"),
                                                    Sort.Order.desc("id"))));
                    case ENDING_SOON ->
                            campaignRepository.findPublicFeed(
                                    state,
                                    category,
                                    query,
                                    withSort(
                                            pageable,
                                            Sort.by(
                                                    Sort.Order.asc("deadline").nullsLast(),
                                                    Sort.Order.desc("approvedAt"),
                                                    Sort.Order.desc("id"))));
                    case MOST_RAISED ->
                            campaignRepository.findPublicFeedByMostRaised(
                                    state, category, query, withSort(pageable, Sort.unsorted()));
                };

        return toResponsePage(page);
    }

    /** Returns owner-visible or public campaigns; hidden campaigns respond as not found. */
    @Transactional(readOnly = true)
    public CampaignResponse getCampaignById(Long viewerId, Long campaignId) {
        return toResponse(requireVisibleCampaign(viewerId, campaignId));
    }

    /** Applies campaign visibility to reads from other modules. */
    @Transactional(readOnly = true)
    public Campaign requireVisibleCampaign(Long viewerId, Long campaignId) {
        Campaign campaign = findCampaignOrThrow(campaignId);

        boolean isOwner = viewerId != null && campaign.getCreator().getId().equals(viewerId);
        boolean visible =
                isOwner
                        ? campaign.getLifecycleState() != CampaignLifecycleState.CANCELLED
                        : campaign.getLifecycleState().isPubliclyVisible();
        if (!visible) {
            throw ApiException.notFound("Campaign " + campaignId + " not found");
        }
        return campaign;
    }

    /** Only active campaigns can receive donations. */
    @Transactional(readOnly = true)
    public Campaign requireCampaignAcceptingDonations(Long campaignId) {
        Campaign campaign =
                campaignRepository
                        .findById(campaignId)
                        .orElseThrow(
                                () ->
                                        ApiException.notFound(
                                                "Campaign " + campaignId + " not found"));

        if (campaign.getLifecycleState() != CampaignLifecycleState.ACTIVE) {
            // Public campaigns can disclose why they no longer accept donations.
            throw ApiException.conflict(
                    "Campaign "
                            + campaignId
                            + " is "
                            + campaign.getLifecycleState()
                            + " and is not accepting donations");
        }

        Instant deadline = campaign.getDeadline();
        if (deadline != null && deadline.isBefore(Instant.now())) {
            // The hourly expiry sweep has not caught up yet. Refusing on the deadline rather than
            // on the state closes the window between the two.
            throw ApiException.conflict("Campaign " + campaignId + " has passed its deadline");
        }

        return campaign;
    }

    /** Fundraising terms freeze when a campaign leaves DRAFT. */
    @Transactional
    public CampaignResponse updateCampaign(
            Long userId, Long campaignId, UpdateCampaignRequest request) {
        Campaign campaign = findOwnedCampaignOrThrow(userId, campaignId);

        if (campaign.hasEnded()) {
            throw ApiException.conflict("Cannot update a campaign that has already ended");
        }

        boolean isDraft = campaign.getLifecycleState() == CampaignLifecycleState.DRAFT;
        if (!isDraft
                && (request.goalAmount() != null
                        || request.currency() != null
                        || request.deadline() != null)) {
            throw ApiException.conflict(
                    "Goal, currency and deadline can only be changed while the campaign is a draft");
        }

        if (request.title() != null) {
            campaign.setTitle(request.title());
        }
        if (request.story() != null) {
            campaign.setStory(request.story());
        }
        if (request.category() != null) {
            campaign.setCategory(categoryService.requireAssignable(request.category()));
            // A move out of "others" drops the note; a move into it keeps whatever is sent below.
            if (!campaign.getCategory().isOthers()) {
                campaign.setCategoryNote(null);
            }
        }
        if (request.categoryNote() != null) {
            campaign.setCategoryNote(
                    categoryNoteFor(campaign.getCategory(), request.categoryNote()));
        }
        if (request.beneficiaryType() != null) {
            campaign.setBeneficiaryType(request.beneficiaryType());
        }
        if (request.country() != null) {
            campaign.setCountry(request.country());
        }
        if (request.location() != null) {
            campaign.setLocation(request.location());
        }
        if (request.goalAmount() != null) {
            campaign.setGoalAmount(request.goalAmount());
        }
        if (request.currency() != null) {
            campaign.setCurrency(request.currency());
        }
        if (request.autoAdjustGoal() != null) {
            campaign.setAutoAdjustGoal(request.autoAdjustGoal());
        }
        if (request.coverMediaPath() != null) {
            campaign.setCoverMediaPath(request.coverMediaPath());
        }
        if (request.deadline() != null) {
            campaign.setDeadline(request.deadline());
        }

        log.info("Campaign id={} updated by user id={}", campaignId, userId);
        return toResponse(campaign);
    }

    // Adds an additional image to a campaign, appended after any existing ones.
    @Transactional
    public CampaignResponse addCampaignImage(Long userId, Long campaignId, String filePath) {
        Campaign campaign = findOwnedCampaignOrThrow(userId, campaignId);

        if (campaign.hasEnded()) {
            throw ApiException.conflict("Cannot add an image to a campaign that has already ended");
        }

        int nextSortOrder = campaignImageRepository.findMaxSortOrder(campaignId) + 1;
        campaignImageRepository.save(new CampaignImage(campaign, filePath, nextSortOrder));

        log.info("Image added to campaign id={} by user id={}", campaignId, userId);
        return toResponse(campaign);
    }

    // Removes an additional image from a campaign.
    @Transactional
    public CampaignResponse removeCampaignImage(Long userId, Long campaignId, Long imageId) {
        Campaign campaign = findOwnedCampaignOrThrow(userId, campaignId);

        if (campaign.hasEnded()) {
            throw ApiException.conflict(
                    "Cannot remove an image from a campaign that has already ended");
        }

        CampaignImage image =
                campaignImageRepository
                        .findById(imageId)
                        .orElseThrow(
                                () -> ApiException.notFound("Image " + imageId + " not found"));
        if (!image.getCampaign().getId().equals(campaignId)) {
            throw ApiException.notFound("Image " + imageId + " not found");
        }
        campaignImageRepository.delete(image);

        log.info(
                "Image id={} removed from campaign id={} by user id={}",
                imageId,
                campaignId,
                userId);
        return toResponse(campaign);
    }

    /** Launch allows a pending identity check; approval still requires a verified creator. */
    @Transactional
    public CampaignResponse submitForReview(Long userId, Long campaignId) {
        Campaign campaign = findOwnedCampaignOrThrow(userId, campaignId);

        if (!campaign.getCreator().isVerified() && !hasVerificationInFlight(userId)) {
            throw ApiException.verificationRequired(
                    "Submit your identity verification to launch this campaign");
        }

        transition(campaign::submitForReview);
        log.info("Campaign id={} submitted for review by user id={}", campaignId, userId);
        return toResponse(campaign);
    }

    // Lists campaigns awaiting admin review, oldest submission first. Admin-only.
    @Transactional(readOnly = true)
    public Page<CampaignResponse> reviewQueue(Pageable pageable) {
        return toResponsePage(
                campaignRepository.findByLifecycleStateOrderBySubmittedAtAsc(
                        CampaignLifecycleState.PENDING_REVIEW, pageable));
    }

    // Admin approves or rejects a pending campaign; an approval is auto-rejected if the campaign
    // isn't actually ready.
    @Transactional
    public CampaignResponse reviewCampaign(
            Long adminUserId, Long campaignId, boolean approved, String rejectionReason) {
        Campaign campaign = findCampaignOrThrow(campaignId);

        if (approved) {
            String blocker = readinessBlocker(campaign);
            if (blocker != null) {
                transition(() -> campaign.reject(blocker));
                log.info(
                        "Campaign id={} auto-rejected on review by admin id={}: {}",
                        campaignId,
                        adminUserId,
                        blocker);
                notifyReviewed(campaign, false, blocker);
            } else {
                transition(campaign::activate);
                notifyReviewed(campaign, true, null);
            }
        } else {
            transition(() -> campaign.reject(rejectionReason));
            notifyReviewed(campaign, false, rejectionReason);
        }

        log.info(
                "Campaign id={} reviewed by admin id={} approved={}",
                campaignId,
                adminUserId,
                approved);
        return toResponse(campaign);
    }

    /** Completes an active campaign at its goal; returns false if no transition occurs. */
    @Transactional
    public boolean completeIfGoalReached(Long campaignId) {
        Campaign campaign = findCampaignOrThrow(campaignId);
        if (campaign.getLifecycleState() != CampaignLifecycleState.ACTIVE) {
            return false;
        }

        CampaignFunding funding =
                fundingByCampaign(List.of(campaignId))
                        .getOrDefault(campaignId, CampaignFunding.none(campaignId));
        if (funding.raisedAmount().compareTo(campaign.getGoalAmount()) < 0) {
            return false;
        }

        transition(campaign::complete);
        events.publishEvent(
                new NotificationEvent.CampaignCompleted(
                        Recipient.of(campaign.getCreator()),
                        campaignId,
                        campaign.getTitle(),
                        funding.raisedAmount(),
                        campaign.getGoalAmount(),
                        campaign.getCurrency()));
        log.info(
                "Campaign id={} COMPLETED: raised {} against goal {}",
                campaignId,
                funding.raisedAmount(),
                campaign.getGoalAmount());
        return true;
    }

    /**
     * Deletes drafts and cancels other campaigns. TODO: define refunds for funded cancellations.
     */
    @Transactional
    public void deleteCampaign(Long userId, Long campaignId) {
        Campaign campaign = findOwnedCampaignOrThrow(userId, campaignId);

        if (campaign.getLifecycleState() == CampaignLifecycleState.DRAFT) {
            campaignRepository.delete(campaign);
            log.info("Campaign id={} hard-deleted by user id={}", campaignId, userId);
            return;
        }

        transition(campaign::cancel);
        log.info("Campaign id={} soft-deleted (cancelled) by user id={}", campaignId, userId);
    }

    private void notifyReviewed(Campaign campaign, boolean approved, String reason) {
        events.publishEvent(
                new NotificationEvent.CampaignReviewed(
                        Recipient.of(campaign.getCreator()),
                        campaign.getId(),
                        campaign.getTitle(),
                        approved,
                        reason));
    }

    /** True when the creator has a verification request awaiting an admin decision. */
    private boolean hasVerificationInFlight(Long userId) {
        return verificationRequestRepository
                .findByUserIdAndStatus(userId, VerificationStatus.PENDING)
                .isPresent();
    }

    // Use the entity's creator, even when the viewer is someone else.
    private CampaignResponse toResponse(Campaign campaign) {
        List<CampaignResponse.CampaignImageResponse> images =
                campaignImageRepository
                        .findByCampaignIdOrderBySortOrderAsc(campaign.getId())
                        .stream()
                        .map(CampaignService::toImage)
                        .toList();
        CampaignFunding funding =
                fundingByCampaign(List.of(campaign.getId()))
                        .getOrDefault(campaign.getId(), CampaignFunding.none(campaign.getId()));
        return toResponse(campaign, images, funding);
    }

    // Page variant: one image query and one funding query for the whole page rather than one of
    // each per campaign.
    private Page<CampaignResponse> toResponsePage(Page<Campaign> campaigns) {
        List<Long> ids = campaigns.map(Campaign::getId).getContent();
        if (ids.isEmpty()) {
            return campaigns.map(
                    campaign ->
                            toResponse(
                                    campaign, List.of(), CampaignFunding.none(campaign.getId())));
        }

        Map<Long, List<CampaignResponse.CampaignImageResponse>> imagesByCampaign =
                new LinkedHashMap<>();
        for (CampaignImage image :
                campaignImageRepository.findByCampaignIdInOrderByCampaignIdAscSortOrderAsc(ids)) {
            imagesByCampaign
                    .computeIfAbsent(image.getCampaign().getId(), key -> new ArrayList<>())
                    .add(toImage(image));
        }
        Map<Long, CampaignFunding> funding = fundingByCampaign(ids);

        return campaigns.map(
                campaign ->
                        toResponse(
                                campaign,
                                imagesByCampaign.getOrDefault(campaign.getId(), List.of()),
                                funding.getOrDefault(
                                        campaign.getId(), CampaignFunding.none(campaign.getId()))));
    }

    /** Settled totals keyed by campaign id; campaigns with nothing settled are absent. */
    private Map<Long, CampaignFunding> fundingByCampaign(List<Long> campaignIds) {
        return donationRepository.fundingByCampaignIds(campaignIds, DonationStatus.SUCCESS).stream()
                .collect(Collectors.toMap(CampaignFunding::campaignId, Function.identity()));
    }

    private static CampaignResponse.CampaignImageResponse toImage(CampaignImage image) {
        return new CampaignResponse.CampaignImageResponse(image.getId(), image.getFilePath());
    }

    private CampaignResponse toResponse(
            Campaign campaign,
            List<CampaignResponse.CampaignImageResponse> images,
            CampaignFunding funding) {
        return CampaignResponse.builder()
                .id(campaign.getId())
                .creatorId(campaign.getCreator().getId())
                .creatorName(campaign.getCreator().getFullName())
                .creatorAvatarUrl(UserResponse.avatarUrl(campaign.getCreator().getAvatarMediaId()))
                .title(campaign.getTitle())
                .story(campaign.getStory())
                .category(CategoryRef.from(campaign.getCategory()))
                .categoryNote(campaign.getCategoryNote())
                .beneficiaryType(campaign.getBeneficiaryType())
                .country(campaign.getCountry())
                .location(campaign.getLocation())
                .goalAmount(campaign.getGoalAmount())
                .currency(campaign.getCurrency())
                .raisedAmount(funding.raisedAmount())
                .donationCount(funding.donationCount())
                .coverMediaPath(campaign.getCoverMediaPath())
                .images(images)
                .lifecycleState(campaign.getLifecycleState())
                .rejectionReason(campaign.getRejectionReason())
                .deadline(campaign.getDeadline())
                .createdAt(campaign.getCreatedAt())
                .updatedAt(campaign.getUpdatedAt())
                .submittedAt(campaign.getSubmittedAt())
                .approvedAt(campaign.getApprovedAt())
                .build();
    }

    /** Keeps a custom cause note only with the "others" category. */
    private static String categoryNoteFor(Category category, String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        if (!category.isOthers()) {
            throw ApiException.badRequest(
                    "categoryNote is only allowed with the '"
                            + Category.OTHERS_SLUG
                            + "' category");
        }
        return note.trim();
    }

    // Returns why a campaign isn't ready to go live, or null if it is.
    private String readinessBlocker(Campaign campaign) {
        if (!campaign.getCreator().isVerified()) {
            return "Creator is not a verified creator";
        }
        if (campaign.getStory() == null || campaign.getStory().isBlank()) {
            return "Campaign story is required before it can go live";
        }
        if (campaign.getCoverMediaPath() == null || campaign.getCoverMediaPath().isBlank()) {
            return "A cover image is required before it can go live";
        }
        return null;
    }

    // Re-issues a pageable with the feed's own ordering. The sort is decided here, not by the
    // client, because a caller-supplied sort on a fetch-joined query could name any column.
    private static Pageable withSort(Pageable pageable, Sort sort) {
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }

    // Finds a campaign by id, or throws not-found.
    private Campaign findCampaignOrThrow(Long campaignId) {
        return campaignRepository
                .findById(campaignId)
                .orElseThrow(() -> ApiException.notFound("Campaign " + campaignId + " not found"));
    }

    // Finds a campaign by id and checks the given user owns it, or throws not-found.
    private Campaign findOwnedCampaignOrThrow(Long userId, Long campaignId) {
        Campaign campaign = findCampaignOrThrow(campaignId);
        if (!campaign.getCreator().getId().equals(userId)) {
            // Same response as a missing campaign — confirming someone else's campaign exists is
            // itself a leak.
            throw ApiException.notFound("Campaign " + campaignId + " not found");
        }
        return campaign;
    }

    // Only invalid lifecycle transitions become conflicts.
    private void transition(Runnable transition) {
        try {
            transition.run();
        } catch (IllegalCampaignStateException e) {
            throw ApiException.conflict(e.getMessage());
        }
    }
}
