package com.utp.fleet.internal;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface TrackingSourceRepository extends JpaRepository<TrackingSource, UUID> {
}
