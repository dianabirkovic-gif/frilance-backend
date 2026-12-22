package com.frilanceos.backend.finance;

import com.frilanceos.backend.agency.AgencyConfig;
import com.frilanceos.backend.agency.AgencyConfigRepository;
import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.mail.OutgoingMail;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.portal.ClientPortalLinkRepository;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payment reminders: the agency's payment details, and the button that
 * e-mails a client about an unpaid invoice. The morning mail to the owner is
 * {@link PaymentReminderJob}.
 *
 * <p>A reminder goes only where a person on the team pressed the button, only
 * to the client's own contact e-mail, and at most once a day per invoice — a
 * double click or an impatient second press must not land twice in the
 * client's inbox.
 */
@Service
public class PaymentReminderService {

    /** How long the button waits between two reminders about one invoice. */
    static final Duration REMIND_AGAIN_AFTER = Duration.ofHours(20);

    static final int MAX_PAYMENT_DETAILS = 2000;

    private static final Locale UK = Locale.forLanguageTag("uk-UA");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * {@code issuerName}: who the invoice PDF says it is from (the agency's name,
     * else the owner's). Read-only: ignored when the owner saves the settings.
     */
    public record PaymentSettings(String paymentDetails, boolean reminderEmails, String issuerName) {
    }

    public record ReminderSent(String sentTo, Instant remindedAt) {
    }

    private final FinanceEntryRepository financeEntryRepository;
    private final ClientRepository clientRepository;
    private final ClientPortalLinkRepository portalLinkRepository;
    private final UserAccountRepository userAccountRepository;
    private final AgencyConfigRepository agencyConfigRepository;
    private final AccessService accessService;
    private final OutgoingMail outgoingMail;
    private final String publicUrl;
    private final Clock clock;

    public PaymentReminderService(FinanceEntryRepository financeEntryRepository, ClientRepository clientRepository,
                                  ClientPortalLinkRepository portalLinkRepository,
                                  UserAccountRepository userAccountRepository,
                                  AgencyConfigRepository agencyConfigRepository, AccessService accessService,
                                  OutgoingMail outgoingMail, @Value("${app.public-url:}") String publicUrl) {
        this.financeEntryRepository = financeEntryRepository;
        this.clientRepository = clientRepository;
        this.portalLinkRepository = portalLinkRepository;
        this.userAccountRepository = userAccountRepository;
        this.agencyConfigRepository = agencyConfigRepository;
        this.accessService = accessService;
        this.outgoingMail = outgoingMail;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.clock = Clock.systemDefaultZone();
    }

    // ---- Settings: payment details and the owner's morning mail ----

    @Transactional(readOnly = true)
    public PaymentSettings getSettings(SecurityUser currentUser) {
        accessService.requireView(currentUser, AppSection.FINANCE);
        UserAccount owner = ownerOf(currentUser.getTenantId());
        return new PaymentSettings(owner.getPaymentDetails(), owner.isPaymentReminderEmails(),
                agencyNameOf(currentUser.getTenantId(), owner));
    }

    @Transactional
    public PaymentSettings updateSettings(SecurityUser currentUser, PaymentSettings request) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the owner can change payment settings");
        }
        String details = request.paymentDetails() == null ? null : request.paymentDetails().strip();
        if (details != null && details.isEmpty()) {
            details = null;
        }
        if (details != null && details.length() > MAX_PAYMENT_DETAILS) {
            throw ApiException.badRequest("Payment details are too long").withCode("PAYMENT_DETAILS_TOO_LONG");
        }
        UserAccount owner = ownerOf(currentUser.getTenantId());
        owner.updatePaymentSettings(details, request.reminderEmails());
        return new PaymentSettings(owner.getPaymentDetails(), owner.isPaymentReminderEmails(),
                agencyNameOf(currentUser.getTenantId(), owner));
    }

    // ---- The «Нагадати клієнту» button ----

    @Transactional
    public ReminderSent remindClient(SecurityUser currentUser, UUID entryId) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        UUID tenantId = TenantContext.currentTenantId();
        FinanceEntry entry = financeEntryRepository.findById(entryId)
                .filter(candidate -> candidate.getOwnerId().equals(tenantId))
                .orElseThrow(() -> ApiException.notFound("Finance entry not found"));
        if (entry.getType() != FinanceEntryType.INCOME || entry.isSettled() || entry.getClientId() == null) {
            throw ApiException.conflict("Only an unpaid client invoice can be reminded about")
                    .withCode("NOT_REMINDABLE");
        }
        Client client = clientRepository.findById(entry.getClientId())
                .filter(candidate -> candidate.getOwnerId().equals(tenantId))
                .orElseThrow(() -> ApiException.conflict("The client of this invoice no longer exists")
                        .withCode("NOT_REMINDABLE"));
        String email = client.getContactEmail() == null ? "" : client.getContactEmail().strip();
        if (email.isEmpty()) {
            throw ApiException.badRequest("The client has no contact e-mail").withCode("CLIENT_HAS_NO_EMAIL");
        }
        Instant now = Instant.now(clock);
        if (entry.getClientRemindedAt() != null
                && entry.getClientRemindedAt().plus(REMIND_AGAIN_AFTER).isAfter(now)) {
            throw ApiException.conflict("The client was reminded less than a day ago").withCode("REMINDED_RECENTLY");
        }

        UserAccount owner = ownerOf(tenantId);
        String agency = agencyNameOf(tenantId, owner);
        // The cabinet link of the first person on the client's side who sees payments.
        String cabinet = portalLinkRepository.findByOwnerIdAndClientIdOrderByCreatedAtAsc(tenantId, client.getId())
                .stream()
                .filter(link -> link.seesPayments())
                .findFirst()
                .filter(link -> !publicUrl.isBlank())
                .map(link -> publicUrl + "/portal/" + link.getToken())
                .orElse(null);

        outgoingMail.send(email, "Нагадування про оплату: " + entry.getTitle(),
                clientReminderBody(client, entry, agency, owner.getPaymentDetails(), cabinet, LocalDate.now(clock)));
        entry.markClientReminded(now);
        return new ReminderSent(email, now);
    }

    static String clientReminderBody(Client client, FinanceEntry entry, String agency, String paymentDetails,
                                     String cabinetUrl, LocalDate today) {
        StringBuilder body = new StringBuilder();
        String name = client.getContactName() == null ? "" : client.getContactName().strip();
        body.append(name.isEmpty() ? "Добрий день!" : "Добрий день, " + name + "!").append("\n\n");
        body.append(entry.isOverdue(today)
                ? "Нагадуємо, що термін оплати рахунку вже минув."
                : "Нагадуємо про оплату рахунку.").append("\n\n");
        body.append("Рахунок: ").append(entry.getTitle());
        if (entry.getInvoiceNumber() != null && !entry.getInvoiceNumber().isBlank()) {
            body.append(" (№ ").append(entry.getInvoiceNumber().strip()).append(')');
        }
        body.append('\n');
        body.append("Сума: ").append(money(entry.getAmount(), entry.getCurrency())).append('\n');
        if (entry.getDueDate() != null) {
            body.append("Термін оплати: ").append(DATE.format(entry.getDueDate())).append('\n');
        }
        if (paymentDetails != null && !paymentDetails.isBlank()) {
            body.append("\nРеквізити для оплати:\n").append(paymentDetails.strip()).append('\n');
        }
        if (cabinetUrl != null) {
            body.append("\nУсі рахунки й статус оплати є у вашому кабінеті: ").append(cabinetUrl).append('\n');
        }
        body.append("\nЯкщо ви вже оплатили, дякуємо! Тоді просто не зважайте на цей лист.\n");
        if (agency != null && !agency.isBlank()) {
            body.append("\n").append(agency).append('\n');
        }
        return body.toString();
    }

    public static String money(BigDecimal amount, String currency) {
        NumberFormat format = NumberFormat.getNumberInstance(UK);
        format.setMinimumFractionDigits(amount.stripTrailingZeros().scale() > 0 ? 2 : 0);
        format.setMaximumFractionDigits(2);
        String unit = currency == null || "UAH".equals(currency) ? "грн" : currency;
        return format.format(amount) + " " + unit;
    }

    private UserAccount ownerOf(UUID tenantId) {
        return userAccountRepository.findById(tenantId)
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    private String agencyNameOf(UUID tenantId, UserAccount owner) {
        return agencyConfigRepository.findById(tenantId)
                .map(AgencyConfig::getAgencyName)
                .filter(name -> !name.isBlank())
                .orElse(owner.getFullName());
    }
}
