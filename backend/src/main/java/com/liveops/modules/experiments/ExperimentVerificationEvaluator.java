package com.liveops.modules.experiments;

import com.liveops.modules.experiments.RegressionDtos.*;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class ExperimentVerificationEvaluator {

    public MetricsDeltaView computeDelta(
            MetricSnapshotView before,
            MetricSnapshotView during,
            MetricSnapshotView after
    ) {
        double bErr = before != null ? before.errorRatePct() : 0.0;
        double dErr = during != null ? during.errorRatePct() : 0.0;
        double aErr = after != null ? after.errorRatePct() : 0.0;

        double bLat = before != null ? before.avgLatencyMs() : 0.0;
        double dLat = during != null ? during.avgLatencyMs() : 0.0;
        double aLat = after != null ? after.avgLatencyMs() : 0.0;

        double bPool = before != null ? before.dbPoolUsagePct() : 0.0;
        double dPool = during != null ? during.dbPoolUsagePct() : 0.0;

        int bQueue = before != null ? before.queueDepth() : 0;
        int dQueue = during != null ? during.queueDepth() : 0;

        return new MetricsDeltaView(
                round2(dErr - bErr),
                round2(dLat - bLat),
                round2(dPool - bPool),
                dQueue - bQueue,
                round2(aErr),
                round2(aLat)
        );
    }

    public CriteriaEvaluationView evaluate(
            ExperimentFailureType failureType,
            MetricSnapshotView before,
            MetricSnapshotView during,
            MetricSnapshotView after,
            boolean cleanupVerified,
            VerificationCriteriaSpec criteria
    ) {
        List<String> passed = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        MetricsDeltaView delta = computeDelta(before, during, after);

        boolean reproduced = isFailureReproduced(failureType, before, during, delta, criteria);
        if (reproduced) {
            passed.add(reproductionDescription(failureType, during, delta));
        } else {
            failed.add("Fault signature was not reproduced during injection (" + failureType + ")");
        }

        if (cleanupVerified) {
            passed.add("Allowlisted fault cleanup verified via target reset");
        } else {
            failed.add("Fault cleanup verification failed after experiment window");
        }

        boolean recovered = after != null
                && after.healthy()
                && after.errorRatePct() <= criteria.maxPostCleanupErrorRatePct()
                && (after.activeFaults() == null || after.activeFaults().isEmpty());

        if (recovered && failureType == ExperimentFailureType.SERVICE_LATENCY && criteria.maxPostCleanupLatencyMs() > 0) {
            if (after.avgLatencyMs() > criteria.maxPostCleanupLatencyMs()) {
                recovered = false;
                failed.add("Post-cleanup latency " + round2(after.avgLatencyMs())
                        + "ms exceeded limit " + criteria.maxPostCleanupLatencyMs() + "ms");
            }
        }

        if (recovered) {
            passed.add("Post-cleanup recovery verified: target healthy with errorRate="
                    + round2(after.errorRatePct()) + "%");
        } else if (after == null) {
            failed.add("Post-cleanup metrics unavailable");
        } else {
            failed.add("Recovery check failed: healthy=" + after.healthy()
                    + ", errorRate=" + round2(after.errorRatePct())
                    + "%, remainingFaults=" + (after.activeFaults() != null ? after.activeFaults().size() : 0));
        }

        boolean meetsRepro = !criteria.requireFailureReproduced() || reproduced;
        boolean meetsCleanup = !criteria.requireFaultResetVerified() || cleanupVerified;
        boolean meetsRecovery = !criteria.requireRecoveryVerified() || recovered;
        boolean overallPass = meetsRepro && meetsCleanup && meetsRecovery;

        String summary = overallPass
                ? "Verified: failure reproduced (" + failureType + ") and recovered within criteria."
                : "Failed verification checks: " + String.join("; ", failed);

        return new CriteriaEvaluationView(
                reproduced,
                cleanupVerified,
                recovered,
                overallPass,
                passed,
                failed,
                summary
        );
    }

    private boolean isFailureReproduced(
            ExperimentFailureType failureType,
            MetricSnapshotView before,
            MetricSnapshotView during,
            MetricsDeltaView delta,
            VerificationCriteriaSpec criteria
    ) {
        if (during == null) {
            return false;
        }
        return switch (failureType) {
            case SERVICE_LATENCY ->
                    delta.latencyDeltaMs() >= Math.max(50.0, criteria.minLatencyDeltaMs())
                            || (!during.healthy() && during.avgLatencyMs() > (before != null ? before.avgLatencyMs() : 0.0));
            case HTTP_FAILURE ->
                    delta.errorRateDeltaPct() >= Math.max(5.0, criteria.minErrorRateDeltaPct())
                            || during.probeFailures() > (before != null ? before.probeFailures() : 0)
                            || !during.healthy();
            case PAYMENT_TIMEOUT ->
                    !during.healthy()
                            || delta.errorRateDeltaPct() >= Math.max(10.0, criteria.minErrorRateDeltaPct())
                            || during.probeFailures() > (before != null ? before.probeFailures() : 0)
                            || delta.latencyDeltaMs() >= 400.0;
            case QUEUE_BACKLOG ->
                    delta.queueDepthDelta() >= 1
                            || !during.healthy()
                            || delta.latencyDeltaMs() >= Math.max(100.0, criteria.minLatencyDeltaMs());
            case DB_POOL_STRESS ->
                    !during.healthy()
                            || during.dbPoolUsagePct() >= 80.0
                            || delta.dbPoolDeltaPct() >= 25.0
                            || during.probeFailures() > (before != null ? before.probeFailures() : 0);
        };
    }

    private String reproductionDescription(
            ExperimentFailureType failureType,
            MetricSnapshotView during,
            MetricsDeltaView delta
    ) {
        return switch (failureType) {
            case SERVICE_LATENCY -> "Latency spike reproduced (+" + delta.latencyDeltaMs() + "ms)";
            case HTTP_FAILURE -> "HTTP 500 error spike reproduced (+" + delta.errorRateDeltaPct()
                    + "% error rate, " + during.probeFailures() + " probe failures)";
            case PAYMENT_TIMEOUT -> "Payment gateway timeout reproduced (health=" + during.healthHttpStatus()
                    + ", errorRate=" + round2(during.errorRatePct()) + "%)";
            case QUEUE_BACKLOG -> "Queue backlog reproduced (queueDelta=+" + delta.queueDepthDelta()
                    + ", workerLatency=" + round2(during.avgLatencyMs()) + "ms)";
            case DB_POOL_STRESS -> "DB pool stress reproduced (dbPool=" + round2(during.dbPoolUsagePct())
                    + "%, failures=" + during.probeFailures() + ")";
        };
    }

    private static double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}
