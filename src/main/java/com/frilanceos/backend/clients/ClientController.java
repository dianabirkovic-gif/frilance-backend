package com.frilanceos.backend.clients;

import com.frilanceos.backend.clients.dto.ClientResponse.AssigneeDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientDetailDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientListItemDto;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.EmptyTrashResultDto;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.TrashDto;
import com.frilanceos.backend.clients.dto.CreateClientRequest;
import com.frilanceos.backend.clients.dto.UpdateClientAssigneesRequest;
import com.frilanceos.backend.clients.dto.UpdateClientRequest;
import com.frilanceos.backend.clients.dto.UpdateClientStatusRequest;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/clients")
public class ClientController {

    private final ClientService clientService;
    private final ClientTrashService trashService;

    public ClientController(ClientService clientService, ClientTrashService trashService) {
        this.clientService = clientService;
        this.trashService = trashService;
    }

    /** The team roster the assignee picker offers — see ClientService#listAssignableMembers. */
    @GetMapping("/assignable-members")
    public List<AssigneeDto> assignableMembers(@AuthenticationPrincipal SecurityUser currentUser) {
        return clientService.listAssignableMembers(currentUser);
    }

    @GetMapping
    public ResponseEntity<List<ClientListItemDto>> listClients(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(clientService.listClients(currentUser));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ClientDetailDto> getClient(@AuthenticationPrincipal SecurityUser currentUser,
                                                      @PathVariable UUID id) {
        return ResponseEntity.ok(clientService.getClient(currentUser, id));
    }

    @PostMapping
    public ResponseEntity<ClientDetailDto> createClient(@AuthenticationPrincipal SecurityUser currentUser,
                                                         @Valid @RequestBody CreateClientRequest request) {
        return ResponseEntity.ok(clientService.createClient(currentUser, request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ClientDetailDto> updateClient(@AuthenticationPrincipal SecurityUser currentUser,
                                                         @PathVariable UUID id,
                                                         @Valid @RequestBody UpdateClientRequest request) {
        return ResponseEntity.ok(clientService.updateClient(currentUser, id, request));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ClientDetailDto> updateClientStatus(@AuthenticationPrincipal SecurityUser currentUser,
                                                                @PathVariable UUID id,
                                                                @Valid @RequestBody UpdateClientStatusRequest request) {
        return ResponseEntity.ok(clientService.updateClientStatus(currentUser, id, request));
    }

    @PutMapping("/{id}/assignees")
    public ClientDetailDto updateAssignees(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID id,
                                            @Valid @RequestBody UpdateClientAssigneesRequest request) {
        return clientService.updateClientAssignees(currentUser, id, request);
    }

    /** «Видалити»: moves the client to the trash, from where it can be restored. Owner-only. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteClient(@AuthenticationPrincipal SecurityUser currentUser,
                                              @PathVariable UUID id) {
        trashService.moveToTrash(currentUser, id);
        return ResponseEntity.noContent().build();
    }

    /** The trash: deleted clients and when each will be purged. Owner-only. */
    @GetMapping("/trash")
    public ResponseEntity<TrashDto> trash(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(trashService.list(currentUser));
    }

    @PostMapping("/{id}/restore")
    public ResponseEntity<Void> restoreClient(@AuthenticationPrincipal SecurityUser currentUser,
                                               @PathVariable UUID id) {
        trashService.restore(currentUser, id);
        return ResponseEntity.noContent().build();
    }

    /** Deletes a client already in the trash for good. An active client is a 404 here. */
    @DeleteMapping("/{id}/permanent")
    public ResponseEntity<Void> purgeClient(@AuthenticationPrincipal SecurityUser currentUser,
                                             @PathVariable UUID id) {
        trashService.purge(currentUser, id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/trash")
    public ResponseEntity<EmptyTrashResultDto> emptyTrash(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(trashService.emptyTrash(currentUser));
    }
}
