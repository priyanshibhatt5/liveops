package com.liveops;

import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.ExperimentVerificationEvaluator;
import com.liveops.modules.experiments.RegressionDtos.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExperimentVerificationEvaluatorTest {

    private final ExperimentVerificationEvaluator evaluator = new ExperimentVerificationEvaluator();

    @Test
    void verifiesAllFiveAllowlistedFailureClassesWithPassAndFailPaths() {
        MetricSnapshotView healthyBefore = new MetricSnapshotView(
                true, 200, 0.0, 28.0, 10.0, 1, 2, 0, List.of(), Map.of(), Instant.now());
        MetricSnapshotView healthyAfter = new MetricSnapshotView(
                true, 200, 0.0, 30.0, 10.0, 1, 2, 0, List.of(), Map.of(), Instant.now());

        // 1. SERVICE_LATENCY pass & fail-not-reproduced
        MetricSnapshotView latencyDuring = new MetricSnapshotView(
                true, 200, 0.0, 680.0, 10.0, 1, 4, 0, List.of("latency:650ms"), Map.of(), Instant.now());
        VerificationCriteriaSpec latCriteria = new VerificationCriteriaSpec(true, true, true, 0.0, 250.0, 5.0, 500.0, 3);
        assertTrue(evaluator.evaluate(ExperimentFailureType.SERVICE_LATENCY, healthyBefore, latencyDuring, healthyAfter, true, latCriteria).passed());
        assertFalse(evaluator.evaluate(ExperimentFailureType.SERVICE_LATENCY, healthyBefore, healthyBefore, healthyAfter, true, latCriteria).passed());

        // 2. HTTP_FAILURE pass & fail-recovery-unverified
        MetricSnapshotView httpDuring = new MetricSnapshotView(
                false, 503, 75.0, 55.0, 10.0, 1, 6, 4, List.of("http_500:75%"), Map.of(), Instant.now());
        MetricSnapshotView unrecoveredAfter = new MetricSnapshotView(
                false, 503, 50.0, 50.0, 10.0, 1, 2, 1, List.of("http_500:75%"), Map.of(), Instant.now());
        VerificationCriteriaSpec errCriteria = new VerificationCriteriaSpec(true, true, true, 15.0, 0.0, 5.0, 500.0, 3);
        assertTrue(evaluator.evaluate(ExperimentFailureType.HTTP_FAILURE, healthyBefore, httpDuring, healthyAfter, true, errCriteria).passed());
        CriteriaEvaluationView failedRecovery = evaluator.evaluate(
                ExperimentFailureType.HTTP_FAILURE, healthyBefore, httpDuring, unrecoveredAfter, false, errCriteria);
        assertFalse(failedRecovery.passed());
        assertTrue(failedRecovery.failureReproduced());
        assertFalse(failedRecovery.recoveryVerified());
        assertFalse(failedRecovery.cleanupVerified());

        // 3. PAYMENT_TIMEOUT pass
        MetricSnapshotView payDuring = new MetricSnapshotView(
                false, 503, 100.0, 2120.0, 20.0, 1, 4, 4, List.of("payment_timeout"), Map.of(), Instant.now());
        assertTrue(evaluator.evaluate(ExperimentFailureType.PAYMENT_TIMEOUT, healthyBefore, payDuring, healthyAfter, true, errCriteria).passed());

        // 4. QUEUE_BACKLOG pass
        MetricSnapshotView queueDuring = new MetricSnapshotView(
                false, 503, 0.0, 1200.0, 10.0, 14, 5, 0, List.of("queue_backlog"), Map.of(), Instant.now());
        VerificationCriteriaSpec queueCriteria = new VerificationCriteriaSpec(true, true, true, 0.0, 100.0, 5.0, 600.0, 3);
        assertTrue(evaluator.evaluate(ExperimentFailureType.QUEUE_BACKLOG, healthyBefore, queueDuring, healthyAfter, true, queueCriteria).passed());

        // 5. DB_POOL_STRESS pass
        MetricSnapshotView dbDuring = new MetricSnapshotView(
                false, 503, 100.0, 2500.0, 100.0, 2, 4, 4, List.of("db_pool_exhaustion"), Map.of(), Instant.now());
        assertTrue(evaluator.evaluate(ExperimentFailureType.DB_POOL_STRESS, healthyBefore, dbDuring, healthyAfter, true, errCriteria).passed());
    }
}
