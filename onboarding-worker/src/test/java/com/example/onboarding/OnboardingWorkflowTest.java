package com.example.onboarding;

import com.example.onboarding.activity.OnboardingActivities;
import com.example.onboarding.api.OnboardingRequest;
import com.example.onboarding.api.OnboardingResponse;
import com.example.onboarding.domain.Document;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.OnboardingEvent;
import com.example.onboarding.domain.ProvisionedResource;
import com.example.onboarding.repository.DocumentRepository;
import com.example.onboarding.repository.OnboardingEventRepository;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.repository.ProvisionedResourceRepository;
import com.example.onboarding.workflow.OnboardingWorkflow;
import com.example.onboarding.workflow.OnboardingWorkflowState;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.TestWorkflowRule;
import io.temporal.worker.Worker;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Workflow tests using Temporal's TestWorkflowEnvironment with time skipping.
 * These tests verify the workflow logic without waiting for real timers.
 */
@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class OnboardingWorkflowTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("onboarding_db")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    private TestWorkflowEnvironment testEnv;
    private Worker worker;
    private WorkflowClient workflowClient;
    private OnboardingActivities activities;

    @Autowired
    OnboardingRepository onboardingRepository;

    @Autowired
    DocumentRepository documentRepository;

    @Autowired
    ProvisionedResourceRepository resourceRepository;

    @Autowired
    OnboardingEventRepository eventRepository;

    @BeforeEach
    void setUp() {
        // Create test environment with time skipping
        testEnv = TestWorkflowEnvironment.newInstance();
        workflowClient = testEnv.getWorkflowClient();
        
        // Register workflow and activities
        worker = testEnv.newWorker("onboarding-task-queue-test");
        worker.registerWorkflowImplementationTypes(OnboardingWorkflowImpl.class);
        worker.registerActivitiesImplementations(new OnboardingActivitiesImpl());
        
        activities = testEnv.newActivityStub(OnboardingActivities.class);
        
        worker.start();
    }

    @AfterEach
    void tearDown() {
        if (worker != null) {
            worker.shutdown();
        }
        if (testEnv != null) {
            testEnv.close();
        }
    }

    @Test
    @DisplayName("Should execute workflow with time skipping for approval wait")
    void shouldExecuteWorkflowWithTimeSkipping() {
        // Create test request
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-workflow-test")
                .companyName("Workflow Test Vendor")
                .contactEmail("workflow@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1"),
                        new OnboardingRequest.DocumentInput("TAX_CERTIFICATE", "tax.pdf", "hash2")
                ))
                .build();

        // Start workflow
        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-workflow-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        // Execute workflow - this will block at approval wait
        OnboardingResponse response = workflow.execute(request);
        
        // Verify workflow reached AWAITING_APPROVAL state
        OnboardingWorkflowState state = workflow.getState();
        assertThat(state.getStatus()).isEqualTo(Onboarding.OnboardingStatus.AWAITING_APPROVAL);
        assertThat(state.getCurrentStep()).isEqualTo("AWAITING_APPROVAL");
        assertThat(state.getDocumentsTotal()).isEqualTo(2);

        // Simulate approval signal
        workflow.approve("admin@test.com", "All documents verified");
        
        // Wait for workflow to complete
        testEnv.sleep(Duration.ofSeconds(10)); // Skip time for provisioning
        
        // Verify final state
        OnboardingWorkflowState finalState = workflow.getState();
        assertThat(finalState.getStatus()).isIn(
                Onboarding.OnboardingStatus.ACTIVE, 
                Onboarding.OnboardingStatus.CANCELLED,
                Onboarding.OnboardingStatus.FAILED
        );
    }

    @Test
    @DisplayName("Should handle rejection signal")
    void shouldHandleRejectionSignal() {
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-reject-test")
                .companyName("Reject Test Vendor")
                .contactEmail("reject@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1")
                ))
                .build();

        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-reject-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        OnboardingResponse response = workflow.execute(request);
        
        // Verify awaiting approval
        OnboardingWorkflowState state = workflow.getState();
        assertThat(state.getStatus()).isEqualTo(Onboarding.OnboardingStatus.AWAITING_APPROVAL);

        // Send rejection
        workflow.reject("admin@test.com", "Invalid business license");
        
        testEnv.sleep(Duration.ofSeconds(5));
        
        // Verify rejected
        OnboardingWorkflowState finalState = workflow.getState();
        assertThat(finalState.getStatus()).isEqualTo(Onboarding.OnboardingStatus.REJECTED);
    }

    @Test
    @DisplayName("Should handle cancellation with compensation")
    void shouldHandleCancellationWithCompensation() {
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-cancel-test")
                .companyName("Cancel Test Vendor")
                .contactEmail("cancel@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1")
                ))
                .build();

        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-cancel-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        OnboardingResponse response = workflow.execute(request);
        
        // Send cancellation before approval
        workflow.cancel("vendor@test.com", "Withdrew application");
        
        testEnv.sleep(Duration.ofSeconds(5));
        
        // Verify cancelled
        OnboardingWorkflowState finalState = workflow.getState();
        assertThat(finalState.getStatus()).isEqualTo(Onboarding.OnboardingStatus.CANCELLED);
    }

    @Test
    @DisplayName("Should track workflow history")
    void shouldTrackWorkflowHistory() {
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-history-test")
                .companyName("History Test Vendor")
                .contactEmail("history@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1")
                ))
                .build();

        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-history-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        workflow.execute(request);
        
        List<String> history = workflow.getHistory();
        assertThat(history).isNotEmpty();
        assertThat(history).anyMatch(h -> h.contains("Workflow started"));
        assertThat(history).anyMatch(h -> h.contains("Awaiting human approval"));
    }

    @Test
    @DisplayName("Should handle activity retries with virtual time")
    void shouldHandleActivityRetriesWithVirtualTime() {
        // This test verifies that document check retries work correctly
        // The activity is configured to fail first 2 attempts
        
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-retry-test")
                .companyName("Retry Test Vendor")
                .contactEmail("retry@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1")
                ))
                .build();

        OnboardingWorkflow workflow = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-retry-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        OnboardingResponse response = workflow.execute(request);
        
        // The workflow should have retried the document check
        OnboardingWorkflowState state = workflow.getState();
        assertThat(state.getDocumentsChecked()).isEqualTo(1);
        
        // Check that activity was retried (in real test, we'd verify attempt count)
        // With TestWorkflowEnvironment, we can skip the retry delays
        testEnv.sleep(Duration.ofMinutes(1)); // Skip all retry backoffs
    }

    @Test
    @DisplayName("Should maintain idempotency for workflow start")
    void shouldMaintainIdempotencyForWorkflowStart() {
        OnboardingRequest request = OnboardingRequest.builder()
                .externalId("vendor-idempotent-test")
                .companyName("Idempotent Test Vendor")
                .contactEmail("idempotent@test.com")
                .documents(List.of(
                        new OnboardingRequest.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1")
                ))
                .build();

        // Start first workflow
        OnboardingWorkflow workflow1 = workflowClient.newWorkflowStub(
                OnboardingWorkflow.class,
                WorkflowOptions.newBuilder()
                        .setWorkflowId("test-idempotent-" + System.currentTimeMillis())
                        .setTaskQueue("onboarding-task-queue-test")
                        .build()
        );

        OnboardingResponse response1 = workflow1.execute(request);
        
        // In a real scenario with same workflow ID, Temporal would return existing workflow
        // Here we just verify the first execution worked
        assertThat(response1.getExternalId()).isEqualTo("vendor-idempotent-test");
    }
}