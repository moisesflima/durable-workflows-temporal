package com.example.onboarding.api;

import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.OnboardingEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Detailed onboarding response with history")
public class OnboardingDetailResponse {

    @Schema(description = "Onboarding unique identifier", example = "11111111-1111-1111-1111-111111111111")
    private UUID onboardingId;

    @Schema(description = "External identifier", example = "vendor-12345")
    private String externalId;

    @Schema(description = "Company name", example = "Acme Corporation")
    private String companyName;

    @Schema(description = "Contact email", example = "contact@acme.com")
    private String contactEmail;

    @Schema(description = "Contact person name", example = "John Smith")
    private String contactName;

    @Schema(description = "Current onboarding status", example = "AWAITING_APPROVAL")
    private Onboarding.OnboardingStatus status;

    @Schema(description = "Temporal workflow ID", example = "onboarding-vendor-12345")
    private String temporalWorkflowId;

    @Schema(description = "Temporal run ID", example = "run-abc123")
    private String temporalRunId;

    @Schema(description = "Idempotency key used", example = "idem-abc123")
    private String idempotencyKey;

    @Schema(description = "Approver identifier", example = "admin@company.com")
    private String approvedBy;

    @Schema(description = "Approval reason", example = "All documents verified")
    private String approvalReason;

    @Schema(description = "Rejector identifier", example = "admin@company.com")
    private String rejectedBy;

    @Schema(description = "Rejection reason", example = "Invalid business license")
    private String rejectionReason;

    @Schema(description = "Creation timestamp", example = "2024-01-15T10:00:00Z")
    private Instant createdAt;

    @Schema(description = "Last update timestamp", example = "2024-01-15T10:15:00Z")
    private Instant updatedAt;

    @Schema(description = "Completion timestamp", example = "2024-01-15T10:30:00Z")
    private Instant completedAt;

    @Schema(description = "Event history")
    private List<EventSummary> history;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "Summary of an onboarding event")
    public static class EventSummary {
        @Schema(description = "Event type", example = "DOCUMENT_CHECK_COMPLETED")
        private OnboardingEvent.EventType eventType;

        @Schema(description = "Actor who triggered the event", example = "system")
        private String actor;

        @Schema(description = "Reason or details", example = "All 3 documents verified")
        private String reason;

        @Schema(description = "Event timestamp", example = "2024-01-15T10:05:00Z")
        private Instant createdAt;
    }

    public static OnboardingDetailResponse from(Onboarding onboarding, List<OnboardingEvent> events) {
        return OnboardingDetailResponse.builder()
                .onboardingId(onboarding.getId())
                .externalId(onboarding.getExternalId())
                .companyName(onboarding.getCompanyName())
                .contactEmail(onboarding.getContactEmail())
                .contactName(onboarding.getContactName())
                .status(onboarding.getStatus())
                .temporalWorkflowId(onboarding.getTemporalWorkflowId())
                .temporalRunId(onboarding.getTemporalRunId())
                .idempotencyKey(onboarding.getIdempotencyKey())
                .approvedBy(onboarding.getApprovedBy())
                .approvalReason(onboarding.getApprovalReason())
                .rejectedBy(onboarding.getRejectedBy())
                .rejectionReason(onboarding.getRejectionReason())
                .createdAt(onboarding.getCreatedAt())
                .updatedAt(onboarding.getUpdatedAt())
                .completedAt(onboarding.getCompletedAt())
                .history(events.stream().map(e -> EventSummary.builder()
                        .eventType(e.getEventType())
                        .actor(e.getActor())
                        .reason(e.getReason())
                        .createdAt(e.getCreatedAt())
                        .build()).toList())
                .build();
    }
}