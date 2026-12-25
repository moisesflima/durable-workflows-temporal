package com.example.onboarding.api;

import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.OnboardingEvent;
import com.example.onboarding.repository.OnboardingEventRepository;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.workflow.OnboardingWorkflow;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;

@RestController
@RequestMapping("/api/onboardings")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Onboardings", description = "B2B vendor onboarding workflow management")
public class OnboardingController {

    private final OnboardingRepository onboardingRepository;
    private final OnboardingEventRepository eventRepository;
    private final WorkflowClient workflowClient;

    @PostMapping
    @Operation(summary = "Start onboarding workflow", description = "Creates a new onboarding workflow with idempotency key")
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "Workflow started",
            content = @Content(schema = @Schema(implementation = OnboardingResponse.class))),
        @ApiResponse(responseCode = "409", description = "Duplicate idempotency key or external ID"),
        @ApiResponse(responseCode = "400", description = "Invalid request")
    })
    public ResponseEntity<OnboardingResponse> startOnboarding(
            @Valid @RequestBody OnboardingRequest request,
            @Parameter(description = "Idempotency key for duplicate prevention") 
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {

        log.info("POST /api/onboardings externalId={} idempotencyKey={}", request.getExternalId(), idempotencyKey);

        // Check idempotency key
        if (idempotencyKey != null) {
            Optional<Onboarding> existing = onboardingRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                log.info("Duplicate idempotency key, returning existing onboarding: {}", existing.get().getId());
                return ResponseEntity.status(HttpStatus.CONFLICT).body(OnboardingResponse.from(existing.get()));
            }
        }

        // Check external ID
        Optional<Onboarding> existingByExternal = onboardingRepository.findByExternalId(request.getExternalId());
        if (existingByExternal.isPresent()) {
            log.info("Duplicate external ID, returning existing onboarding: {}", existingByExternal.get().getId());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(OnboardingResponse.from(existingByExternal.get()));
        }

        // Create onboarding record
        Onboarding onboarding = Onboarding.builder()
                .externalId(request.getExternalId())
                .companyName(request.getCompanyName())
                .contactEmail(request.getContactEmail())
                .contactName(request.getContactName())
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .idempotencyKey(idempotencyKey)
                .build();

        onboarding = onboardingRepository.save(onboarding);

        // Start Temporal workflow
        String workflowId = "onboarding-" + onboarding.getExternalId() + "-" + System.currentTimeMillis();
        
        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId(workflowId)
                        .setTaskQueue("onboarding-task-queue")
                        .setRetryOptions(RetryOptions.newBuilder()
                                .setMaximumAttempts(1) // No retry on workflow level, activities handle retries
                                .build())
                        .build()
        );

        // Start workflow asynchronously
        io.temporal.client.WorkflowExecution execution = WorkflowClient.start(workflow::execute, request);

        // Update onboarding with workflow IDs
        onboarding.setTemporalWorkflowId(execution.getWorkflowId());
        onboarding.setTemporalRunId(execution.getRunId());
        onboarding = onboardingRepository.save(onboarding);

        // Record event
        recordEvent(onboarding.getId(), OnboardingEvent.EventType.WORKFLOW_STARTED, "system", "Workflow started", null);

        return ResponseEntity.accepted().body(OnboardingResponse.from(onboarding));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get onboarding details", description = "Returns onboarding with full event history")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Onboarding found"),
        @ApiResponse(responseCode = "404", description = "Onboarding not found")
    })
    public ResponseEntity<OnboardingDetailResponse> getOnboarding(
            @Parameter(description = "Onboarding UUID") @PathVariable UUID id) {

        log.info("GET /api/onboardings/{}", id);

        Onboarding onboarding = onboardingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Onboarding not found: " + id));

        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(id);

        return ResponseEntity.ok(OnboardingDetailResponse.from(onboarding, events));
    }

    @GetMapping
    @Operation(summary = "List onboardings", description = "Returns paginated list of onboardings, optionally filtered by status")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Successful response")
    })
    public ResponseEntity<Page<OnboardingResponse>> listOnboardings(
            @Parameter(description = "Filter by status") @RequestParam(required = false) Onboarding.OnboardingStatus status,
            @PageableDefault(size = 20) Pageable pageable) {

        log.info("GET /api/onboardings status={}", status);

        Page<Onboarding> onboardings = (status != null)
                ? onboardingRepository.findByStatus(status, pageable)
                : onboardingRepository.findAll(pageable);

        return ResponseEntity.ok(onboardings.map(OnboardingResponse::from));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve onboarding", description = "Signals the workflow to proceed with approval")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Approval signal sent"),
        @ApiResponse(responseCode = "404", description = "Onboarding not found"),
        @ApiResponse(responseCode = "409", description = "Onboarding not in await approval state")
    })
    public ResponseEntity<OnboardingResponse> approveOnboarding(
            @Parameter(description = "Onboarding UUID") @PathVariable UUID id,
            @Valid @RequestBody ApprovalRequest request) {

        log.info("POST /api/onboardings/{}/approve actor={}", id, request.getActor());

        Onboarding onboarding = onboardingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Onboarding not found: " + id));

        if (onboarding.getStatus() != Onboarding.OnboardingStatus.AWAITING_APPROVAL) {
            throw new IllegalStateException("Onboarding not in AWAITING_APPROVAL state: " + onboarding.getStatus());
        }

        // Send signal to workflow
        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                onboarding.getTemporalWorkflowId()
        );
        workflow.approve(request.getActor(), request.getReason());

        // Update local state (workflow will also update via activity)
        onboarding.setApprovedBy(request.getActor());
        onboarding.setApprovalReason(request.getReason());
        onboarding = onboardingRepository.save(onboarding);

        recordEvent(onboarding.getId(), OnboardingEvent.EventType.APPROVED, request.getActor(), request.getReason(), null);

        return ResponseEntity.ok(OnboardingResponse.from(onboarding));
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject onboarding", description = "Signals the workflow to reject the onboarding")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Rejection signal sent"),
        @ApiResponse(responseCode = "404", description = "Onboarding not found"),
        @ApiResponse(responseCode = "409", description = "Onboarding not in await approval state")
    })
    public ResponseEntity<OnboardingResponse> rejectOnboarding(
            @Parameter(description = "Onboarding UUID") @PathVariable UUID id,
            @Valid @RequestBody ApprovalRequest request) {

        log.info("POST /api/onboardings/{}/reject actor={}", id, request.getActor());

        Onboarding onboarding = onboardingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Onboarding not found: " + id));

        if (onboarding.getStatus() != Onboarding.OnboardingStatus.AWAITING_APPROVAL) {
            throw new IllegalStateException("Onboarding not in AWAITING_APPROVAL state: " + onboarding.getStatus());
        }

        // Send signal to workflow
        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                onboarding.getTemporalWorkflowId()
        );
        workflow.reject(request.getActor(), request.getReason());

        // Update local state
        onboarding.setRejectedBy(request.getActor());
        onboarding.setRejectionReason(request.getReason());
        onboarding = onboardingRepository.save(onboarding);

        recordEvent(onboarding.getId(), OnboardingEvent.EventType.REJECTED, request.getActor(), request.getReason(), null);

        return ResponseEntity.ok(OnboardingResponse.from(onboarding));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel onboarding", description = "Requests cancellation and triggers compensation")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Cancellation signal sent"),
        @ApiResponse(responseCode = "404", description = "Onboarding not found"),
        @ApiResponse(responseCode = "409", description = "Onboarding not cancellable")
    })
    public ResponseEntity<OnboardingResponse> cancelOnboarding(
            @Parameter(description = "Onboarding UUID") @PathVariable UUID id,
            @Valid @RequestBody CancellationRequest request) {

        log.info("POST /api/onboardings/{}/cancel actor={}", id, request.getActor());

        Onboarding onboarding = onboardingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Onboarding not found: " + id));

        // Check if cancellable
        Onboarding.OnboardingStatus status = onboarding.getStatus();
        if (status == Onboarding.OnboardingStatus.ACTIVE || 
            status == Onboarding.OnboardingStatus.COMPLETED ||
            status == Onboarding.OnboardingStatus.CANCELLED) {
            throw new IllegalStateException("Onboarding not cancellable in state: " + status);
        }

        // Send signal to workflow
        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                onboarding.getTemporalWorkflowId()
        );
        workflow.cancel(request.getActor(), request.getReason());

        recordEvent(onboarding.getId(), OnboardingEvent.EventType.CANCELLATION_REQUESTED, request.getActor(), request.getReason(), null);

        return ResponseEntity.ok(OnboardingResponse.from(onboarding));
    }

    @GetMapping("/{id}/events")
    @Operation(summary = "Get onboarding event history", description = "Returns paginated audit trail of onboarding events")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Successful response"),
        @ApiResponse(responseCode = "404", description = "Onboarding not found")
    })
    public ResponseEntity<Page<OnboardingEventResponse>> getOnboardingEvents(
            @Parameter(description = "Onboarding UUID") @PathVariable UUID id,
            @PageableDefault(size = 50) Pageable pageable) {

        log.info("GET /api/onboardings/{}/events", id);

        Onboarding onboarding = onboardingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Onboarding not found: " + id));

        Page<OnboardingEvent> events = eventRepository.findByOnboardingId(id, pageable);

        return ResponseEntity.ok(events.map(this::toEventResponse));
    }

    private OnboardingEventResponse toEventResponse(OnboardingEvent event) {
        return OnboardingEventResponse.builder()
                .eventId(event.getId())
                .eventType(event.getEventType())
                .actor(event.getActor())
                .reason(event.getReason())
                .createdAt(event.getCreatedAt())
                .build();
    }

    private void recordEvent(UUID onboardingId, OnboardingEvent.EventType type, String actor, String reason, String payload) {
        OnboardingEvent event = OnboardingEvent.builder()
                .onboardingId(onboardingId)
                .eventType(type)
                .actor(actor)
                .reason(reason)
                .payload(payload)
                .build();
        eventRepository.save(event);
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "Onboarding event response")
    public static class OnboardingEventResponse {
        private UUID eventId;
        private OnboardingEvent.EventType eventType;
        private String actor;
        private String reason;
        private Instant createdAt;
    }

    @ResponseStatus(HttpStatus.NOT_FOUND)
    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }

    @ResponseStatus(HttpStatus.CONFLICT)
    public static class IllegalStateException extends RuntimeException {
        public IllegalStateException(String message) {
            super(message);
        }
    }
}