package com.example.onboarding.api;

import com.example.onboarding.domain.Onboarding;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Response from onboarding workflow operations")
public class OnboardingResponse {

    @Schema(description = "Onboarding unique identifier", example = "11111111-1111-1111-1111-111111111111")
    private UUID onboardingId;

    @Schema(description = "External identifier", example = "vendor-12345")
    private String externalId;

    @Schema(description = "Company name", example = "Acme Corporation")
    private String companyName;

    @Schema(description = "Current onboarding status", example = "RECEIVED")
    private Onboarding.OnboardingStatus status;

    @Schema(description = "Temporal workflow ID", example = "onboarding-vendor-12345")
    private String temporalWorkflowId;

    @Schema(description = "Temporal run ID", example = "run-abc123")
    private String temporalRunId;

    @Schema(description = "Creation timestamp", example = "2024-01-15T10:00:00Z")
    private Instant createdAt;

    @Schema(description = "Completion timestamp", example = "2024-01-15T10:30:00Z")
    private Instant completedAt;

    public static OnboardingResponse from(Onboarding onboarding) {
        return OnboardingResponse.builder()
                .onboardingId(onboarding.getId())
                .externalId(onboarding.getExternalId())
                .companyName(onboarding.getCompanyName())
                .status(onboarding.getStatus())
                .temporalWorkflowId(onboarding.getTemporalWorkflowId())
                .temporalRunId(onboarding.getTemporalRunId())
                .createdAt(onboarding.getCreatedAt())
                .completedAt(onboarding.getCompletedAt())
                .build();
    }
}