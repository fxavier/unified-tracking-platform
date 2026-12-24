package com.utp.fleet.internal;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface TrackingSourceRepository extends JpaRepository<TrackingSource, UUID> {

    /** Makes assigning and revoking one tracker run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TrackingSource> findWithLockById(UUID id);
}
