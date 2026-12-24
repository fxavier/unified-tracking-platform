package com.utp.alerts.internal;

import com.utp.audit.ExpiringData;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class AlertRetention {

    /** A condition that still lasts keeps its alert. First, because deleting a crossing also deletes its alert, uncounted. */
    @Bean
    @Order(0)
    ExpiringData expiringAlerts(JdbcClient jdbc) {
        return ExpiringData.rows(jdbc, "alert", "occurred_at < :expired AND (crossing_id IS NOT NULL OR ended_at IS NOT NULL)");
    }
}
