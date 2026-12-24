package com.utp.fleet.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

interface TrackedEntityRepository extends JpaRepository<TrackedEntity, UUID> {

    @EntityGraph(attributePaths = "vehicle")
    List<TrackedEntity> findAllByOrderByName();
}
