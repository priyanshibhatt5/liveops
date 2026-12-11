package com.liveops.modules.intelligence;

import com.liveops.modules.intelligence.MlClientService.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class IntelligenceDtos {

    private IntelligenceDtos() {
    }

    public record SimilarityFeedbackRequest(
            @NotNull UUID similarIncidentId,
            boolean helpful,
            @Size(max = 500) String note
    ) {}

    public record SimilarityFeedbackView(
            UUID id,
            UUID incidentId,
            UUID similarIncidentId,
            boolean helpful,
            String note,
            UUID submittedById,
            Instant createdAt
    ) {}

    public record AnnotatedSimilarIncidentView(
            String incidentId,
            String serviceName,
            String title,
            double similarityScore,
            List<String> sharedTokens,
            String rationale,
            Boolean feedbackHelpful,
            String feedbackNote
    ) {}

    public record IncidentIntelligenceReportView(
            UUID snapshotId,
            UUID incidentId,
            UUID serviceId,
            String serviceName,
            FingerprintResponseDto fingerprint,
            List<AnnotatedSimilarIncidentView> similarIncidents,
            boolean similarInsufficientData,
            double similarUncertainty,
            List<RootCauseCandidateDto> rootCauseCandidates,
            boolean rootCauseInsufficientData,
            double rootCauseUncertainty,
            RecurrenceRiskResponseDto recurrenceRisk,
            List<RankedRemediationActionDto> rankedRemediations,
            String modelVersion,
            boolean fallbackUsed,
            boolean insufficientData,
            Instant computedAt
    ) {}

    public record IntelligenceHistorySummaryView(
            UUID snapshotId,
            UUID incidentId,
            String fingerprintHash,
            String modelVersion,
            boolean fallbackUsed,
            boolean insufficientData,
            Double recurrenceRiskScore,
            String recurrenceRiskBand,
            Instant computedAt
    ) {}
}
