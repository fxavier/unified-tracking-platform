package com.utp.fleet.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface TrackedEntityRepository extends JpaRepository<TrackedEntity, UUID> {

    @EntityGraph(attributePaths = "vehicle")
    List<TrackedEntity> findAllByOrderByName();

    /** Makes archiving, bringing back and deleting one entity run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TrackedEntity> findWithLockById(UUID id);
}
