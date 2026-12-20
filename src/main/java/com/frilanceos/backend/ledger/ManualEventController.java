package com.frilanceos.backend.ledger;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.ledger.ManualEventService.CreatedEvent;
import com.frilanceos.backend.ledger.ManualEventService.NewEvent;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** «+» → «Подія». */
@RestController
public class ManualEventController {

    private final ManualEventService service;

    public ManualEventController(ManualEventService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/events")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedEvent create(@AuthenticationPrincipal SecurityUser currentUser, @Valid @RequestBody NewEvent request) {
        return service.create(currentUser, request);
    }

    @DeleteMapping("/api/v1/events/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        service.delete(currentUser, id);
    }
}
