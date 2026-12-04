package com.fonja.admin.service;

import com.fonja.admin.dto.AdminOverviewResponse;
import com.fonja.admin.dto.AdminUserResponse;
import com.fonja.campaign.entity.CampaignLifecycleState;
import com.fonja.campaign.repository.CampaignRepository;
import com.fonja.common.exception.ApiException;
import com.fonja.donation.entity.DonationStatus;
import com.fonja.donation.repository.DonationRepository;
import com.fonja.payout.entity.PayoutStatus;
import com.fonja.payout.repository.PayoutRequestRepository;
import com.fonja.user.dto.UserResponse;
import com.fonja.user.entity.Role;
import com.fonja.user.entity.User;
import com.fonja.user.repository.UserRepository;
import com.fonja.user.service.UserService;
import com.fonja.verification.entity.VerificationStatus;
import com.fonja.verification.repository.VerificationRequestRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private final UserRepository userRepository;
    private final UserService userService;
    private final CampaignRepository campaignRepository;
    private final VerificationRequestRepository verificationRepository;
    private final PayoutRequestRepository payoutRepository;
    private final DonationRepository donationRepository;

    public AdminService(
            UserRepository userRepository,
            UserService userService,
            CampaignRepository campaignRepository,
            VerificationRequestRepository verificationRepository,
            PayoutRequestRepository payoutRepository,
            DonationRepository donationRepository) {
        this.userRepository = userRepository;
        this.userService = userService;
        this.campaignRepository = campaignRepository;
        this.verificationRepository = verificationRepository;
        this.payoutRepository = payoutRepository;
        this.donationRepository = donationRepository;
    }

    @Transactional(readOnly = true)
    public AdminOverviewResponse overview() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<AdminOverviewResponse.TrendPoint> trends =
                java.util.stream.IntStream.rangeClosed(6, 0)
                        .mapToObj(
                                daysAgo -> {
                                    LocalDate date = today.minusDays(daysAgo);
                                    Instant from = date.atStartOfDay().toInstant(ZoneOffset.UTC);
                                    Instant to =
                                            date.plusDays(1)
                                                    .atStartOfDay()
                                                    .toInstant(ZoneOffset.UTC);
                                    return new AdminOverviewResponse.TrendPoint(
                                            date,
                                            userRepository.countByCreatedAtBetween(from, to),
                                            donationRepository.countByStatusAndCreatedAtBetween(
                                                    DonationStatus.SUCCESS, from, to));
                                })
                        .toList();

        return new AdminOverviewResponse(
                userRepository.count(),
                userRepository.countByVerifiedTrue(),
                campaignRepository.countByLifecycleState(CampaignLifecycleState.PENDING_REVIEW),
                verificationRepository.countByStatus(VerificationStatus.PENDING),
                verificationRepository.countByStatus(VerificationStatus.APPROVED),
                verificationRepository.countByStatus(VerificationStatus.REJECTED),
                payoutRepository.countByStatusIn(
                        List.of(PayoutStatus.REQUESTED, PayoutStatus.PROCESSING)),
                donationRepository.sumAmountByStatus(DonationStatus.SUCCESS),
                trends);
    }

    @Transactional(readOnly = true)
    public List<AdminUserResponse> admins() {
        return userRepository.findByRolesContaining(Role.ADMIN, Sort.by("createdAt")).stream()
                .map(user -> new AdminUserResponse(UserResponse.from(user), true))
                .toList();
    }

    @Transactional
    public AdminUserResponse grantAdmin(Long actorId, Long targetId) {
        User target = userService.requireById(targetId);
        target.grantRole(Role.ADMIN);
        log.warn("Administrator access granted by user id={} to user id={}", actorId, targetId);
        return new AdminUserResponse(UserResponse.from(target), true);
    }

    @Transactional
    public AdminUserResponse grantAdminByEmail(String email) {
        User target =
                userRepository
                        .findByEmailIgnoreCase(email.trim())
                        .orElseThrow(
                                () -> ApiException.notFound("No Fonja user exists for " + email));
        target.grantRole(Role.ADMIN);
        log.warn("Administrator access bootstrapped for email={}", target.getEmail());
        return new AdminUserResponse(UserResponse.from(target), true);
    }

    @Transactional
    public AdminUserResponse revokeAdmin(Long actorId, Long targetId) {
        User target = userService.requireById(targetId);
        if (!target.hasRole(Role.ADMIN)) {
            return new AdminUserResponse(UserResponse.from(target), false);
        }
        if (userRepository.countByRolesContaining(Role.ADMIN) <= 1) {
            throw ApiException.conflict("The last administrator cannot be removed");
        }
        target.revokeRole(Role.ADMIN);
        log.warn("Administrator access revoked by user id={} from user id={}", actorId, targetId);
        return new AdminUserResponse(UserResponse.from(target), false);
    }
}
