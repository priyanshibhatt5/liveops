package com.liveops.modules.experiments;

import com.liveops.modules.experiments.RegressionDtos.*;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Contract for executing strictly allowlisted fault-injection actions
 * against an isolated target service instance. Implementations must never
 * execute arbitrary shell commands or target production workloads.
 */
public interface AllowlistedFaultExecutor {

    MetricSnapshotView probeTarget(
            String baseUrl,
            String component,
            int probeCount,
            int maxConcurrentProbes,
            BooleanSupplier cancelled
    );

    List<String> injectAllowlistedFault(
            String baseUrl,
            ExperimentFailureType failureType,
            FaultParametersSpec faultParams,
            ResourceLimitsSpec resourceLimits
    );

    boolean resetAllowlistedFaults(
            String baseUrl,
            ExperimentFailureType failureType
    );
}
