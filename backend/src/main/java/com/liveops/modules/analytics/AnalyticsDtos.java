package com.liveops.modules.analytics;

import com.liveops.domain.IncidentSeverity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AnalyticsDtos {
    private AnalyticsDtos() {
    }

    public record FilterSummary(
            UUID organizationId,
            String organizationName,
            Instant from,
            Instant to,
            UUID applicationId,
            UUID serviceId,
            IncidentSeverity severity,
            int servicesMatchedCount
    ) {
    }

    public record ReliabilitySummaryMetrics(
            long totalIncidents,
            long openIncidents,
            long acknowledgedOrInvestigatingIncidents,
            long resolvedIncidents,
            long slaBreachedIncidents,
            double slaCompliancePercent,
            double meanTimeToAckSeconds,
            double meanTimeToResolveSeconds,
            double overallAvailabilityPercent,
            long recurringIncidentCount,
            double recurrenceRatePercent,
            long totalAlertsInPeriod,
            long deduplicatedAlertsSaved,
            long remediationExecutionsCount,
            Double remediationVerificationRatePercent
    ) {
    }

    public record IncidentFrequencyPoint(
            String date,
            long total,
            long critical,
            long high,
            long medium,
            long low,
            long resolved
    ) {
    }

    public record SeverityLatencyStat(
            String severity,
            long incidentCount,
            double meanTimeToAckSeconds,
            double meanTimeToResolveSeconds,
            long slaBreachedCount
    ) {
    }

    public record ServiceAvailabilityPoint(
            UUID serviceId,
            String serviceName,
            String status,
            long totalChecks,
            long healthyChecks,
            double availabilityPercent,
            double avgLatencyMs,
            long incidentCount,
            long scenarioCount,
            long verifiedScenarioCount
    ) {
    }

    public record RecurringPatternView(
            String fingerprint,
            String sampleTitle,
            long occurrenceCount,
            Instant lastSeenAt,
            UUID latestIncidentId
    ) {
    }

    public record AnomalyFrequencyPoint(
            String date,
            long evaluatedCount,
            long anomalousCount,
            double avgAnomalyScore
    ) {
    }

    public record AnomalySummary(
            long totalEvaluated,
            long totalAnomalous,
            double anomalyRatePercent,
            List<AnomalyFrequencyPoint> dailySeries
    ) {
    }

    public record FalsePositiveSummary(
            Double feedbackFalsePositiveRatePercent,
            long unhelpfulFeedbackCount,
            long totalFeedbackCount,
            long nonEscalatedAnomalyCount,
            long totalAnomalousReadingsCount,
            double nonEscalatedAnomalyRatioPercent,
            long deduplicatedAlertsSaved,
            boolean insufficientFeedbackData,
            String methodologyNote
    ) {
    }

    public record RootCausePerformanceView(
            long snapshotsComputed,
            long mlEngineSnapshots,
            long heuristicFallbackSnapshots,
            double averageTopCandidateScorePercent,
            Double operatorHelpfulRatePercent,
            long helpfulFeedbackCount,
            long totalFeedbackCount
    ) {
    }

    public record RegressionCoverageView(
            long totalServicesInScope,
            long servicesWithVerifiedScenarios,
            double serviceCoveragePercent,
            long totalScenarios,
            long verifiedScenarios,
            long approvedScenarios,
            long candidateScenarios
    ) {
    }

    public record ExperimentOutcomeTrendPoint(
            String date,
            long total,
            long passed,
            long failed
    ) {
    }

    public record ExperimentSuccessSummary(
            long totalExecutions,
            long passedExecutions,
            long failedExecutions,
            long cancelledOrTimedOutExecutions,
            Double passRatePercent,
            List<ExperimentOutcomeTrendPoint> dailyTrend
    ) {
    }

    public record DeploymentRiskHistoryPoint(
            UUID assessmentId,
            UUID serviceId,
            String serviceName,
            String repoFullName,
            Integer prNumber,
            String commitSha,
            double riskScore,
            String decision,
            boolean experimentExecuted,
            Instant evaluatedAt
    ) {
    }

    public record DeploymentRiskSummary(
            long totalAssessments,
            long passCount,
            long warningCount,
            long blockCount,
            double averageRiskScore,
            long experimentsExecutedCount,
            List<DeploymentRiskHistoryPoint> history
    ) {
    }

    public record ReliabilityAnalyticsView(
            FilterSummary filters,
            ReliabilitySummaryMetrics summary,
            List<IncidentFrequencyPoint> incidentFrequency,
            List<SeverityLatencyStat> latencyBySeverity,
            List<ServiceAvailabilityPoint> serviceAvailability,
            List<RecurringPatternView> recurringPatterns,
            AnomalySummary anomalyFrequency,
            FalsePositiveSummary falsePositiveMetrics,
            RootCausePerformanceView rootCausePerformance,
            RegressionCoverageView regressionCoverage,
            ExperimentSuccessSummary experimentSuccess,
            DeploymentRiskSummary deploymentRisk
    ) {
    }
}
