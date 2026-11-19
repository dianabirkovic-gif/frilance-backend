package com.frilanceos.backend.targets;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TargetTaskRepository extends JpaRepository<TargetTask, UUID> {

    /** The board: tasks of the clients this member may see — never every client of the tenant unless established first. */
    List<TargetTask> findByOwnerIdAndClientIdIn(UUID ownerId, Collection<UUID> clientIds);
}
