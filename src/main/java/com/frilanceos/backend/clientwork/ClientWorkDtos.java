package com.frilanceos.backend.clientwork;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** What the requests and agreements endpoints send and receive, for the agency and the cabinet alike. */
public final class ClientWorkDtos {

    private ClientWorkDtos() {
    }

    public record ClientRequestDto(String id, String clientId, String title, String details, boolean urgent,
                                   ClientRequestStatus status, Instant createdAt, Instant doneAt,
                                   /** Who on the client's side sent it, when the cabinet knows. */
                                   String requestedBy) {
    }

    /** From the cabinet's «Новий запит» form. */
    public record NewClientRequest(@NotBlank @Size(max = 200) String title, @Size(max = 4000) String details,
                                   boolean urgent) {
    }

    public record RequestStatusUpdate(@NotNull ClientRequestStatus status) {
    }

    /** {@code text} null or blank when nothing is written yet. */
    public record AgreementDto(String text, Instant updatedAt) {
    }

    public record AgreementUpdate(@Size(max = 4000) String text) {
    }
}
