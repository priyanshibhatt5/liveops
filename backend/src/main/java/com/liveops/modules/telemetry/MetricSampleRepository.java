package com.liveops.modules.telemetry;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MetricSampleRepository extends JpaRepository<MetricSample, UUID> {

    List<MetricSample> findByTenantIdAndServiceIdAndRecordedAtBetweenOrderByRecordedAtDesc(
            UUID tenantId, UUID serviceId, Instant from, Instant to, Pageable pageable);

    List<MetricSample> findByTenantIdAndServiceIdAndMetricNameAndRecordedAtBetweenOrderByRecordedAtDesc(
            UUID tenantId, UUID serviceId, String metricName, Instant from, Instant to, Pageable pageable);

    List<MetricSample> findTop50ByTenantIdAndServiceIdAndMetricNameOrderByRecordedAtDesc(
            UUID tenantId, UUID serviceId, String metricName);

    @Modifying
    @Query("DELETE FROM MetricSample m WHERE m.ingestedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
