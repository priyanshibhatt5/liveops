package com.liveops.modules.remediation;

import com.liveops.modules.experiments.RegressionDtos.MetricSnapshotView;

import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Contract for executing strictly allowlisted recovery commands against target services
 * and independently verifying actual post-command health metrics.
 */
public interface AllowlistedRemediationExecutor {

    record RemediationCommandResult(
            boolean commandSucceeded,
            int httpStatus,
            String message,
            Map<String, Object> rollbackState
    ) {}

    MetricSnapshotView probeHealth(
            String baseUrl,
            String component,
            BooleanSupplier cancelled
    );

    RemediationCommandResult executeAllowlistedAction(
            String baseUrl,
            String actionName,
            String component,
            Map<String, Object> parameters,
            int requestTimeoutSeconds
    );
}
