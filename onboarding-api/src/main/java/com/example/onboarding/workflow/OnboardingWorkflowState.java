package com.example.onboarding.workflow;

import com.example.onboarding.domain.Onboarding;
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
public class OnboardingWorkflowState {

    private UUID onboardingId;
    private String externalId;
    private String companyName;
    private Onboarding.OnboardingStatus status;
    private String currentStep;
    private int documentsTotal;
    private int documentsChecked;
    private int documentsValid;
    private int resourcesProvisioned;
    private String approver;
    private String approvalReason;
    private String rejectionReason;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant completedAt;
    private List<String> history;
}