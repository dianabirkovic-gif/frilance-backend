package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.targets.dto.CreateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetBoardDto;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetTaskDto;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskStatusRequest;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/target")
public class TargetController {

    private final TargetService targetService;

    public TargetController(TargetService targetService) {
        this.targetService = targetService;
    }

    @GetMapping("/tasks")
    public ResponseEntity<TargetBoardDto> getBoard(@AuthenticationPrincipal SecurityUser currentUser,
                                                   @RequestParam(required = false) UUID clientId) {
        return ResponseEntity.ok(targetService.getBoard(currentUser, clientId));
    }

    @PostMapping("/tasks")
    public ResponseEntity<TargetTaskDto> createTask(@AuthenticationPrincipal SecurityUser currentUser,
                                                    @Valid @RequestBody CreateTargetTaskRequest request) {
        return ResponseEntity.ok(targetService.createTask(currentUser, request));
    }

    @PutMapping("/tasks/{id}")
    public ResponseEntity<TargetTaskDto> updateTask(@AuthenticationPrincipal SecurityUser currentUser,
                                                    @PathVariable UUID id,
                                                    @Valid @RequestBody UpdateTargetTaskRequest request) {
        return ResponseEntity.ok(targetService.updateTask(currentUser, id, request));
    }

    @PatchMapping("/tasks/{id}/status")
    public ResponseEntity<TargetTaskDto> updateStatus(@AuthenticationPrincipal SecurityUser currentUser,
                                                      @PathVariable UUID id,
                                                      @Valid @RequestBody UpdateTargetTaskStatusRequest request) {
        return ResponseEntity.ok(targetService.updateStatus(currentUser, id, request));
    }

    @DeleteMapping("/tasks/{id}")
    public ResponseEntity<Void> deleteTask(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        targetService.deleteTask(currentUser, id);
        return ResponseEntity.noContent().build();
    }
}
