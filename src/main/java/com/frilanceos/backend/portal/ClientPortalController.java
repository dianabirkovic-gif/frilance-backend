package com.frilanceos.backend.portal;

import com.frilanceos.backend.clientwork.ClientWorkDtos.ClientRequestDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.NewClientRequest;
import com.frilanceos.backend.portal.PortalDtos.DecisionRequest;
import com.frilanceos.backend.portal.PortalDtos.PortalDto;
import com.frilanceos.backend.portal.PortalDtos.PortalPostDto;
import com.frilanceos.backend.contentplan.PostMediaController;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The client cabinet itself. Open to anyone holding the link (see
 * SecurityConfig): the token in the path is the whole of the client's access.
 */
@RestController
@RequestMapping("/api/v1/portal/{token}")
public class ClientPortalController {

    private final ClientPortalService portalService;
    private final PortalTelegramService telegramService;

    public ClientPortalController(ClientPortalService portalService, PortalTelegramService telegramService) {
        this.portalService = portalService;
        this.telegramService = telegramService;
    }

    /** «Сповіщення в Telegram» for this person: whether the bot is there and whether they connected it. */
    @GetMapping("/telegram")
    public ResponseEntity<PortalTelegramService.PortalTelegramStatus> telegram(@PathVariable String token) {
        return ResponseEntity.ok(telegramService.status(token));
    }

    @PostMapping("/telegram/link")
    public ResponseEntity<PortalTelegramService.PortalTelegramLink> telegramLink(@PathVariable String token) {
        return ResponseEntity.ok(telegramService.start(token));
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/telegram")
    public ResponseEntity<PortalTelegramService.PortalTelegramStatus> telegramOff(@PathVariable String token) {
        return ResponseEntity.ok(telegramService.disconnect(token));
    }

    @GetMapping
    public ResponseEntity<PortalDto> view(@PathVariable String token,
                                          @RequestParam(required = false) String month) {
        return ResponseEntity.ok(portalService.view(token, month));
    }

    /**
     * A post's picture or video. Opened straight from the page (an img or video
     * tag), so no token header: the link in the path is the access, as for the
     * rest of the cabinet. Short private caching keeps scrolling smooth.
     */
    @GetMapping("/media/{mediaId}")
    public ResponseEntity<Resource> media(@PathVariable String token, @PathVariable UUID mediaId) {
        return PostMediaController.serve(portalService.media(token, mediaId), "private, max-age=300");
    }

    @PostMapping("/posts/{postId}/decision")
    public ResponseEntity<PortalPostDto> decide(@PathVariable String token, @PathVariable UUID postId,
                                                @Valid @RequestBody DecisionRequest request) {
        return ResponseEntity.ok(portalService.decide(token, postId, request));
    }

    @PostMapping("/requests")
    public ResponseEntity<ClientRequestDto> newRequest(@PathVariable String token,
                                                       @Valid @RequestBody NewClientRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(portalService.createRequest(token, request));
    }
}
