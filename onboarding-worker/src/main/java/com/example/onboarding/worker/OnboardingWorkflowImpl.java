package com.example.onboarding.worker;

import com.example.onboarding.activity.OnboardingActivities;
import com.example.onboarding.api.OnboardingRequest;
import com.example.onboarding.api.OnboardingResponse;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.OnboardingEvent;
import com.example.onboarding.repository.OnboardingEventRepository;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.repository.DocumentRepository;
import com.example.onboarding.repository.ProvisionedResourceRepository;
import com.example.onboarding.workflow.OnboardingWorkflow;
import com.example.onboarding.workflow.OnboardingWorkflowState;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class OnboardingWorkflowImpl implements OnboardingWorkflow {

    private static final Logger log = Workflow.getLogger(OnboardingWorkflowImpl.class);

    private final OnboardingActivities activities = Workflow.newActivityStub(
            OnboardingActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(60))
                    .setRetryOptions(RetryOptions.newBuilder()
                            .setMaximumAttempts(3)
                            .setInitialInterval(Duration.ofSeconds(5))
                            .setBackoffCoefficient(2.0)
                            .build())
                    .build()
    );

    @Autowired
    private OnboardingRepository onboardingRepository;

    @Autowired
    private OnboardingEventRepository eventRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ProvisionedResourceRepository resourceRepository;

    private OnboardingWorkflowState state;
    private final List<String> history = new ArrayList<>();
    private String approvalReason;
    private String rejectionReason;
    private String canceller;
    private String cancellationReason;
    private boolean approvalReceived = false;
    private boolean rejectionReceived = false;
    private boolean cancellationReceived = false;

    @Override
    public OnboardingResponse execute(OnboardingRequest request) {
        log.info("Starting onboarding workflow for externalId: {}", request.getExternalId());

        // Initialize state
        state = OnboardingWorkflowState.builder()
                .onboardingId(null) // Will be set after initialization
                .externalId(request.getExternalId())
                .companyName(request.getCompanyName())
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .currentStep("INITIALIZING")
                .documentsTotal(request.getDocuments().size())
                .documentsChecked(0)
                .documentsValid(0)
                .resourcesProvisioned(0)
                .createdAt(Instant.now())
                .build();

        addHistory("Workflow started");

        try {
            // Step 1: Initialize onboarding record
            state.setCurrentStep("INITIALIZING");
            Onboarding onboarding = activities.initializeOnboarding(
                    Onboarding.builder()
                            .externalId(request.getExternalId())
                            .companyName(request.getCompanyName())
                            .contactEmail(request.getContactEmail())
                            .contactName(request.getContactName())
                            .status(Onboarding.OnboardingStatus.RECEIVED)
                            .build()
            );
            state.setOnboardingId(onboarding.getId());
            addHistory("Onboarding record created: " + onboarding.getId());

            // Step 2: Create documents
            state.setCurrentStep("CREATING_DOCUMENTS");
            state.setStatus(Onboarding.OnboardingStatus.CHECKING);
            List<OnboardingActivities.DocumentInput> docInputs = request.getDocuments().stream()
                    .map(d -> new OnboardingActivities.DocumentInput(d.getDocumentType(), d.getFileName(), d.getContentHash()))
                    .collect(Collectors.toList());
            List<com.example.onboarding.domain.Document> documents = activities.createDocuments(onboarding.getId(), docInputs);
            addHistory("Created " + documents.size() + " documents for verification");

            // Step 3: Check documents (with retries handled by activity)
            state.setCurrentStep("CHECKING_DOCUMENTS");
            int validCount = 0;
            for (com.example.onboarding.domain.Document doc : documents) {
                Document checked = activities.checkDocument(doc.getId());
                state.setDocumentsChecked(state.getDocumentsChecked() + 1);
                if (checked.getStatus() == Document.DocumentStatus.VALID) {
                    validCount++;
                    state.setDocumentsValid(state.getDocumentsValid() + 1);
                }
            }
            addHistory("Document verification complete: " + validCount + "/" + documents.size() + " valid");

            if (validCount == 0) {
                // No valid documents - fail
                activities.failOnboarding(onboarding.getId(), "No valid documents provided");
                state.setStatus(Onboarding.OnboardingStatus.FAILED);
                state.setCompletedAt(Instant.now());
                addHistory("Workflow failed: no valid documents");
                return OnboardingResponse.from(onboardingRepository.findById(onboarding.getId()).orElseThrow());
            }

            // Step 4: Await approval
            state.setCurrentStep("AWAITING_APPROVAL");
            state.setStatus(Onboarding.OnboardingStatus.AWAITING_APPROVAL);
            addHistory("Awaiting human approval");
            recordEvent(onboarding.getId(), OnboardingEvent.EventType.APPROVAL_REQUESTED, "system", "Approval requested", null);

            // Wait for approval/rejection/cancellation signal
            Workflow.await(() -> approvalReceived || rejectionReceived || cancellationReceived);

            if (rejectionReceived) {
                activities.failOnboarding(onboarding.getId(), "Rejected: " + rejectionReason);
                state.setStatus(Onboarding.OnboardingStatus.REJECTED);
                state.setCompletedAt(Instant.now());
                addHistory("Workflow rejected: " + rejectionReason);
                return OnboardingResponse.from(onboardingRepository.findById(onboarding.getId()).orElseThrow());
            }

            if (cancellationReceived) {
                // Trigger compensation
                state.setCurrentStep("COMPENSATING");
                state.setStatus(Onboarding.OnboardingStatus.CANCELLED);
                compensateResources(onboarding.getId());
                state.setCompletedAt(Instant.now());
                addHistory("Workflow cancelled and compensated: " + cancellationReason);
                return OnboardingResponse.from(onboardingRepository.findById(onboarding.getId()).orElseThrow());
            }

            // Step 5: Provision resources
            state.setCurrentStep("PROVISIONING");
            state.setStatus(Onboarding.OnboardingStatus.PROVISIONING);
            addHistory("Starting resource provisioning");
            recordEvent(onboarding.getId(), OnboardingEvent.EventType.PROVISIONING_STARTED, "system", "Provisioning started", null);

            List<com.example.onboarding.domain.ProvisionedResource> resources = activities.provisionResources(onboarding.getId());
            state.setResourcesProvisioned(resources.size());
            addHistory("Provisioned " + resources.size() + " resources");

            // Step 6: Complete
            activities.completeOnboarding(onboarding.getId());
            state.setStatus(Onboarding.OnboardingStatus.ACTIVE);
            state.setCurrentStep("COMPLETED");
            state.setCompletedAt(Instant.now());
            addHistory("Workflow completed successfully");
            recordEvent(onboarding.getId(), OnboardingEvent.EventType.WORKFLOW_COMPLETED, "system", "Onboarding completed", null);

            return OnboardingResponse.from(onboardingRepository.findById(onboarding.getId()).orElseThrow());

        } catch (Exception e) {
            log.error("Workflow failed: {}", e.getMessage());
            state.setStatus(Onboarding.OnboardingStatus.FAILED);
            state.setCompletedAt(Instant.now());
            addHistory("Workflow failed: " + e.getMessage());
            recordEvent(state.getOnboardingId(), OnboardingEvent.EventType.WORKFLOW_FAILED, "system", e.getMessage(), null);
            throw e;
        }
    }

    @Override
    public void approve(String approver, String reason) {
        log.info("Approval signal received: approver={}, reason={}", approver, reason);
        this.approvalReason = reason;
        this.approvalReceived = true;
        addHistory("Approved by " + approver + ": " + reason);
        recordEvent(state.getOnboardingId(), OnboardingEvent.EventType.APPROVED, approver, reason, null);
    }

    @Override
    public void reject(String rejector, String reason) {
        log.info("Rejection signal received: rejector={}, reason={}", rejector, reason);
        this.rejectionReason = reason;
        this.rejectionReceived = true;
        addHistory("Rejected by " + rejector + ": " + reason);
        recordEvent(state.getOnboardingId(), OnboardingEvent.EventType.REJECTED, rejector, reason, null);
    }

    @Override
    public void cancel(String requester, String reason) {
        log.info("Cancellation signal received: requester={}, reason={}", requester, reason);
        this.canceller = requester;
        this.cancellationReason = reason;
        this.cancellationReceived = true;
        addHistory("Cancelled by " + requester + ": " + reason);
        recordEvent(state.getOnboardingId(), OnboardingEvent.EventType.CANCELLATION_REQUESTED, requester, reason, null);
    }

    @Override
    public OnboardingWorkflowState getState() {
        return state;
    }

    @Override
    public List<String> getHistory() {
        return new ArrayList<>(history);
    }

    private void addHistory(String entry) {
        String timestamped = "[" + Instant.now() + "] " + entry;
        history.add(timestamped);
        log.info("History: {}", timestamped);
    }

    private void recordEvent(UUID onboardingId, OnboardingEvent.EventType type, String actor, String reason, String payload) {
        // This is called from workflow context - in reality we'd use an activity
        // For simplicity, we'll log it; the activity implementation will persist
    }

    private void compensateResources(UUID onboardingId) {
        List<com.example.onboarding.domain.ProvisionedResource> resources = 
                resourceRepository.findByOnboardingIdAndCompensatedFalse(onboardingId);
        
        for (com.example.onboarding.domain.ProvisionedResource resource : resources) {
            try {
                activities.compensateResource(resource.getId());
                addHistory("Compensated resource: " + resource.getResourceId());
                recordEvent(onboardingId, OnboardingEvent.EventType.PROVISIONING_COMPENSATED, "system", 
                        "Compensated " + resource.getResourceType(), null);
            } catch (Exception e) {
                log.error("Failed to compensate resource {}: {}", resource.getId(), e.getMessage());
                addHistory("Compensation failed for: " + resource.getResourceId());
                recordEvent(onboardingId, OnboardingEvent.EventType.PROVISIONING_COMPENSATED, "system", 
                        "Failed to compensate " + resource.getResourceType() + ": " + e.getMessage(), null);
            }
        }
    }
}