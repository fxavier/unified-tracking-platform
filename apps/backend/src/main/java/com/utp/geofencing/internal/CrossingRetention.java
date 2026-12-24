package com.utp.geofencing.internal;

import com.utp.audit.ExpiringData;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class CrossingRetention {

    @Bean
    ExpiringData expiringCrossings(JdbcClient jdbc) {
        return ExpiringData.rows(jdbc, "crossing", "occurred_at < :expired");
    }
}
