package com.frilanceos.backend.billing;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.billing.dto.SubscriptionResponse;
import com.frilanceos.backend.common.exception.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Plans, the free trial and the review bonus. No payment provider is
 * connected yet, so this only records and reports how long a tenant may use
 * the app; it blocks nothing when that runs out. Enforcement comes together
 * with payment, so nobody is locked out without a way to pay.
 */
@Service
public class SubscriptionService {

    /** At most this many reviews per user per day, so the endpoint cannot fill the table. */
    static final int MAX_FEEDBACK_PER_DAY = 5;

    /** Same as {@code FeedbackRequest}'s minimum, counted after trimming spaces. */
    static final int MIN_FEEDBACK_LENGTH = 20;

    private final SubscriptionRepository subscriptionRepository;
    private final FeedbackRepository feedbackRepository;
    private final UserAccountRepository userAccountRepository;
    private final BillingProperties properties;
    private final ApplicationEventPublisher events;

    public SubscriptionService(SubscriptionRepository subscriptionRepository, FeedbackRepository feedbackRepository,
                               UserAccountRepository userAccountRepository, BillingProperties properties,
                               ApplicationEventPublisher events) {
        this.subscriptionRepository = subscriptionRepository;
        this.feedbackRepository = feedbackRepository;
        this.userAccountRepository = userAccountRepository;
        this.properties = properties;
        this.events = events;
    }

    /** Called right after a freelancer or agency owner registers: the trial starts now. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startTrial(UserAccount owner) {
        subscriptionRepository.save(new Subscription(owner.getId(), Plan.forWorkMode(owner.getWorkMode()),
                Instant.now().plus(Duration.ofDays(properties.trialDays()))));
    }

    @Transactional
    public SubscriptionResponse current(UUID tenantId) {
        return toResponse(findOrStart(tenantId), Instant.now());
    }

    /** Owners on the server's free-account list, and so their whole team, never pay. */
    private boolean isFree(UUID tenantId) {
        return !properties.freeAccountEmails().isEmpty() && userAccountRepository.findById(tenantId)
                .map(owner -> properties.isFreeAccount(owner.getEmail()))
                .orElse(false);
    }

    /**
     * Stores a review and, if this tenant has not had it yet, grants the
     * review bonus. Any honest review counts, praise or criticism alike, so
     * the text is not judged — only its length is checked by the request.
     */
    @Transactional
    public SubscriptionResponse leaveFeedback(UUID tenantId, UUID userId, String text) {
        Instant now = Instant.now();
        return toResponse(submit(tenantId, userId, text, FeedbackSubmittedEvent.Source.SITE, now).subscription(), now);
    }

    /**
     * The same review, written to the Telegram bot. Returns whether it earned
     * the bonus, so the bot can say so. A refused review (too short, too many
     * today) changes nothing, so it must not roll back the bot's own update.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public boolean leaveFeedbackFromTelegram(UUID tenantId, UUID userId, String text) {
        return submit(tenantId, userId, text, FeedbackSubmittedEvent.Source.TELEGRAM, Instant.now()).bonusGranted();
    }

    public int reviewBonusDays() {
        return properties.reviewBonusDays();
    }

    private record Submitted(Subscription subscription, boolean bonusGranted) {
    }

    private Submitted submit(UUID tenantId, UUID userId, String text, FeedbackSubmittedEvent.Source source,
                                Instant now) {
        if (feedbackRepository.countByUserIdAndCreatedAtAfter(userId, now.minus(Duration.ofDays(1)))
                >= MAX_FEEDBACK_PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many reviews today. Try again tomorrow.")
                    .withCode("FEEDBACK_LIMIT");
        }
        String review = text.strip();
        if (review.length() < MIN_FEEDBACK_LENGTH) {
            throw ApiException.badRequest("Review is too short").withCode("FEEDBACK_TOO_SHORT");
        }
        feedbackRepository.save(new Feedback(userId, tenantId, review));

        Subscription subscription = findOrStart(tenantId);
        boolean bonus = subscription.reviewBonusAvailable();
        if (bonus) {
            subscription.grantReviewBonus(Duration.ofDays(properties.reviewBonusDays()), now);
        }
        events.publishEvent(new FeedbackSubmittedEvent(userId, tenantId, review, source, bonus));
        return new Submitted(subscription, bonus);
    }

    /**
     * Accounts made before subscriptions existed have no row yet: they get a
     * fresh trial from the first time anyone in the tenant asks. A concurrent
     * first request may insert the same row; the primary key decides and the
     * loser re-reads.
     */
    private Subscription findOrStart(UUID tenantId) {
        return subscriptionRepository.findById(tenantId).orElseGet(() -> {
            UserAccount owner = userAccountRepository.findById(tenantId)
                    .orElseThrow(() -> ApiException.notFound("Account not found"));
            try {
                return subscriptionRepository.saveAndFlush(new Subscription(tenantId,
                        Plan.forWorkMode(owner.getWorkMode()),
                        Instant.now().plus(Duration.ofDays(properties.trialDays()))));
            } catch (DataIntegrityViolationException raced) {
                return subscriptionRepository.findById(tenantId).orElseThrow(() -> raced);
            }
        });
    }

    private SubscriptionResponse toResponse(Subscription s, Instant now) {
        Instant until = s.accessUntil();
        long daysLeft = until.isAfter(now) ? (Duration.between(now, until).toHours() + 23) / 24 : 0;
        SubscriptionStatus status = isFree(s.getOwnerId()) ? SubscriptionStatus.FREE : s.statusAt(now);
        return new SubscriptionResponse(s.getPlan(), properties.priceFor(s.getPlan()), status,
                s.getTrialEndsAt(), s.getPaidUntil(), until, daysLeft, s.reviewBonusAvailable(),
                properties.reviewBonusDays());
    }
}
