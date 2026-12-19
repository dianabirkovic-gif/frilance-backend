package com.frilanceos.backend.clientwork;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientAgreementRepository extends JpaRepository<ClientAgreement, UUID> {

    Optional<ClientAgreement> findByOwnerIdAndClientId(UUID ownerId, UUID clientId);
}
