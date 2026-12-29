package com.frilanceos.backend.ledger;

import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Подія»: an event anyone on the team adds by hand — a Zoom call, a photo shoot, a meeting. It
 * lands in the Overview's «Реєстр подій» and, on its day and the day before, in «На сьогодні».
 * Tied to a client, it is only for the people who see that client.
 */
@Service
public class ManualEventService {

    static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    /**
     * {@code showToClient} null means the usual: a Zoom or a meeting with a client is shown in
     * their cabinet, anything else is not. {@code meetingUrl}: where to join, http(s) only.
     */
    public record NewEvent(@NotBlank @Size(max = 200) String title, @NotNull EventKind kind,
                           @NotNull LocalDate date, LocalTime time, UUID clientId,
                           Boolean showToClient, @Size(max = 500) String meetingUrl) {

        public NewEvent(String title, EventKind kind, LocalDate date, LocalTime time, UUID clientId) {
            this(title, kind, date, time, clientId, null, null);
        }
    }

    public record CreatedEvent(String id) {
    }

    private final EventLogEntryRepository repository;
    private final UserAccountRepository userAccountRepository;
    private final ClientVisibility clientVisibility;

    public ManualEventService(EventLogEntryRepository repository, UserAccountRepository userAccountRepository,
                              ClientVisibility clientVisibility) {
        this.repository = repository;
        this.userAccountRepository = userAccountRepository;
        this.clientVisibility = clientVisibility;
    }

    @Transactional
    public CreatedEvent create(SecurityUser currentUser, NewEvent request) {
        UUID tenantId = TenantContext.currentTenantId();
        String title = request.title().trim();
        if (title.isEmpty()) {
            throw ApiException.badRequest("Title is required");
        }
        UUID clientId = null;
        if (request.clientId() != null) {
            Client client = clientVisibility.findVisibleOrThrow(currentUser, request.clientId());
            clientId = client.getId();
        }
        UserAccount author = userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account not found"));
        LocalTime time = request.time() != null ? request.time() : LocalTime.of(9, 0);
        String url = meetingUrlOf(request.meetingUrl());
        boolean show = request.showToClient() != null
                ? request.showToClient()
                : request.kind() == EventKind.ZOOM || request.kind() == EventKind.MEETING;
        EventLogEntry entry = repository.save(EventLogEntry.manual(tenantId, clientId,
                request.date().atTime(time).atZone(KYIV).toInstant(), initials(author.getFullName()),
                author.getFullName(), title, request.kind(), author.getId()).forClient(show, url));
        return new CreatedEvent(entry.getId().toString());
    }

    /** The one who added it, or the owner, may take it off again. */
    @Transactional
    public void delete(SecurityUser currentUser, UUID id) {
        EventLogEntry entry = repository.findById(id)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .filter(candidate -> candidate.getTag() == EventTag.EVENT)
                .orElseThrow(() -> ApiException.notFound("Event not found"));
        if (!canDelete(currentUser, entry)) {
            throw ApiException.forbidden("Only the one who added the event or the owner can delete it");
        }
        repository.delete(entry);
    }

    public static boolean canDelete(SecurityUser currentUser, EventLogEntry entry) {
        return entry.getTag() == EventTag.EVENT
                && (RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()
                        || currentUser.getUserId().equals(entry.getCreatedBy()));
    }

    /** A link a client may open: http(s) with a host, nothing else (no javascript:, no data:). */
    static String meetingUrlOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String url = raw.strip();
        try {
            java.net.URI uri = new java.net.URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if ((scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null && !uri.getHost().isBlank()) {
                return url;
            }
        } catch (java.net.URISyntaxException e) {
            // falls through to the error below
        }
        throw ApiException.badRequest("Meeting link must start with https://").withCode("EVENT_BAD_MEETING_URL");
    }

    static String initials(String fullName) {
        StringBuilder result = new StringBuilder();
        for (String part : fullName.trim().split("\\s+")) {
            if (!part.isEmpty()) {
                result.append(Character.toUpperCase(part.charAt(0)));
            }
            if (result.length() >= 2) {
                break;
            }
        }
        return result.isEmpty() ? "?" : result.toString();
    }
}
