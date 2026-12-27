package com.frilanceos.backend.clientwork;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.clientwork.ClientWorkDtos.AgreementDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.AgreementUpdate;
import com.frilanceos.backend.clientwork.ClientWorkDtos.ClientRequestDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.NewClientRequest;
import com.frilanceos.backend.clientwork.ClientWorkDtos.RequestStatusUpdate;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A client's requests («Новий запит») and the agreements with them («Домовленості»). Both are
 * part of the Clients section for the team: reading them needs Clients view, answering a request
 * or writing the agreements needs Clients edit, and a member only reaches the clients they are
 * staffed on. The cabinet side takes an already-resolved link (see ClientPortalService).
 */
@Service
public class ClientWorkService {

    /** Open requests one client may have waiting at once: enough for real work, a stop for a stuck button. */
    static final int OPEN_LIMIT = 30;
    /** How many of a client's requests the cabinet lists, newest first. */
    static final int PORTAL_LIST_LIMIT = 30;

    private static final EnumSet<ClientRequestStatus> OPEN =
            EnumSet.of(ClientRequestStatus.NEW, ClientRequestStatus.IN_PROGRESS);

    private final ClientRequestRepository requestRepository;
    private final ClientAgreementRepository agreementRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final ApplicationEventPublisher events;
    private final Clock clock = Clock.systemUTC();

    public ClientWorkService(ClientRequestRepository requestRepository, ClientAgreementRepository agreementRepository,
                             ClientVisibility clientVisibility, AccessService accessService,
                             ApplicationEventPublisher events) {
        this.requestRepository = requestRepository;
        this.agreementRepository = agreementRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.events = events;
    }

    // ---- The team's side ----

    @Transactional(readOnly = true)
    public List<ClientRequestDto> listRequests(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        return requestRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(TenantContext.currentTenantId(),
                client.getId()).stream().map(ClientWorkService::toDto).toList();
    }

    @Transactional
    public ClientRequestDto updateRequestStatus(SecurityUser currentUser, UUID requestId, RequestStatusUpdate update) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        UUID tenantId = TenantContext.currentTenantId();
        ClientRequest request = requestRepository.findById(requestId)
                .filter(candidate -> candidate.getOwnerId().equals(tenantId))
                .orElseThrow(() -> ApiException.notFound("Request not found"));
        clientVisibility.findVisibleOrThrow(currentUser, request.getClientId());
        Instant now = Instant.now(clock);
        String reply = update.reply() != null ? update.reply() : request.getReply();
        if (update.status() == ClientRequestStatus.DECLINED && (reply == null || reply.isBlank())) {
            throw ApiException.badRequest("Say why the request can't be done").withCode("REQUEST_DECLINE_NEEDS_REPLY");
        }
        boolean finished = (update.status() == ClientRequestStatus.DONE || update.status() == ClientRequestStatus.DECLINED)
                && request.getStatus() != update.status();
        boolean answered = update.reply() != null && request.answer(update.reply(), now);
        request.moveTo(update.status(), now);
        // One notice per change: the new status carries the reply with it; a reply alone comes by itself.
        if (finished || answered) {
            RequestDoneEvent.Kind kind = !finished ? RequestDoneEvent.Kind.REPLY
                    : update.status() == ClientRequestStatus.DONE ? RequestDoneEvent.Kind.DONE : RequestDoneEvent.Kind.DECLINED;
            events.publishEvent(new RequestDoneEvent(tenantId, request.getClientId(), request.getTitle(),
                    request.getRequestedByLink(), kind, request.getReply()));
        }
        return toDto(request);
    }

    @Transactional(readOnly = true)
    public AgreementDto getAgreement(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        return agreementRepository.findByOwnerIdAndClientId(TenantContext.currentTenantId(), client.getId())
                .map(agreement -> new AgreementDto(agreement.getText(), agreement.getUpdatedAt()))
                .orElse(new AgreementDto(null, null));
    }

    /** Blank text clears the agreements: the cabinet then shows no «Домовленості» at all. */
    @Transactional
    public AgreementDto saveAgreement(SecurityUser currentUser, UUID clientId, AgreementUpdate update) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        UUID tenantId = TenantContext.currentTenantId();
        String text = update.text() == null ? "" : update.text().strip();
        var existing = agreementRepository.findByOwnerIdAndClientId(tenantId, client.getId());
        if (text.isEmpty()) {
            existing.ifPresent(agreementRepository::delete);
            return new AgreementDto(null, null);
        }
        Instant now = Instant.now(clock);
        ClientAgreement agreement = existing.orElseGet(() -> new ClientAgreement(tenantId, client.getId(), text, now));
        agreement.rewrite(text, now);
        agreementRepository.save(agreement);
        return new AgreementDto(agreement.getText(), agreement.getUpdatedAt());
    }

    /** Open requests of these clients, for the home screen's «На сьогодні». */
    @Transactional(readOnly = true)
    public List<ClientRequest> openRequests(UUID tenantId, Collection<UUID> clientIds) {
        if (clientIds.isEmpty()) {
            return List.of();
        }
        return requestRepository.findByOwnerIdAndClientIdInAndStatusIn(tenantId, clientIds, OPEN);
    }

    // ---- The cabinet's side: the link is already checked ----

    @Transactional
    public ClientRequestDto createFromCabinet(UUID tenantId, Client client, NewClientRequest request) {
        return createFromCabinet(tenantId, client, request, null);
    }

    /** {@code who}: the person in the cabinet who sent it, e.g. "Олена, адміністратор"; null when unknown. */
    @Transactional
    public ClientRequestDto createFromCabinet(UUID tenantId, Client client, NewClientRequest request, String who) {
        return createFromCabinet(tenantId, client, request, who, null);
    }

    /** {@code linkId}: the cabinet link that sent it, so «готово» reaches that person in Telegram. */
    @Transactional
    public ClientRequestDto createFromCabinet(UUID tenantId, Client client, NewClientRequest request, String who,
                                              UUID linkId) {
        String title = request.title() == null ? "" : request.title().strip();
        if (title.isEmpty()) {
            throw ApiException.badRequest("Say what you need").withCode("REQUEST_TITLE_REQUIRED");
        }
        if (requestRepository.countByOwnerIdAndClientIdAndStatus(tenantId, client.getId(), ClientRequestStatus.NEW)
                >= OPEN_LIMIT) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests are waiting", "TOO_MANY_OPEN_REQUESTS");
        }
        String details = request.details() == null || request.details().isBlank() ? null : request.details().strip();
        ClientRequest fresh = new ClientRequest(tenantId, client.getId(), title, details,
                request.urgent(), Instant.now(clock));
        fresh.requestedBy(who);
        fresh.requestedByLink(linkId);
        ClientRequest saved = requestRepository.save(fresh);
        events.publishEvent(new ClientRequestEvent(tenantId, client.getId(), client.getName(), title, details,
                request.urgent(), who));
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public List<ClientRequestDto> forCabinet(UUID tenantId, UUID clientId) {
        return requestRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(tenantId, clientId).stream()
                .limit(PORTAL_LIST_LIMIT)
                .map(ClientWorkService::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public String agreementFor(UUID tenantId, UUID clientId) {
        return agreementRepository.findByOwnerIdAndClientId(tenantId, clientId).map(ClientAgreement::getText).orElse(null);
    }

    static ClientRequestDto toDto(ClientRequest request) {
        return new ClientRequestDto(request.getId().toString(), request.getClientId().toString(), request.getTitle(),
                request.getDetails(), request.isUrgent(), request.getStatus(), request.getCreatedAt(),
                request.getDoneAt(), request.getRequestedBy(), request.getReply(), request.getRepliedAt());
    }
}
