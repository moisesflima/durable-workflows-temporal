package com.example.onboarding;

import com.example.onboarding.activity.OnboardingActivities;
import com.example.onboarding.activity.OnboardingActivitiesImpl;
import com.example.onboarding.api.OnboardingRequest;
import com.example.onboarding.domain.Document;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.OnboardingEvent;
import com.example.onboarding.domain.ProvisionedResource;
import com.example.onboarding.repository.DocumentRepository;
import com.example.onboarding.repository.OnboardingEventRepository;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.repository.ProvisionedResourceRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OnboardingActivitiesTest {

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

    @Autowired
    OnboardingActivities activities;

    @Autowired
    OnboardingRepository onboardingRepository;

    @Autowired
    DocumentRepository documentRepository;

    @Autowired
    ProvisionedResourceRepository resourceRepository;

    @Autowired
    OnboardingEventRepository eventRepository;

    @Test
    @Order(1)
    @DisplayName("Should initialize onboarding")
    void shouldInitializeOnboarding() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-activity-test")
                .companyName("Activity Test Vendor")
                .contactEmail("activity@test.com")
                .contactName("Activity Tester")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();

        Onboarding result = activities.initializeOnboarding(onboarding);

        assertThat(result.getId()).isNotNull();
        assertThat(result.getExternalId()).isEqualTo("vendor-activity-test");
        assertThat(result.getStatus()).isEqualTo(Onboarding.OnboardingStatus.RECEIVED);
        
        // Verify event recorded
        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(result.getId());
        assertThat(events).anyMatch(e -> e.getEventType() == OnboardingEvent.EventType.WORKFLOW_STARTED);
    }

    @Test
    @Order(2)
    @DisplayName("Should create documents")
    void shouldCreateDocuments() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-docs-test")
                .companyName("Docs Test Vendor")
                .contactEmail("docs@test.com")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();
        onboarding = onboardingRepository.save(onboarding);

        List<OnboardingActivities.DocumentInput> inputs = List.of(
                new OnboardingActivities.DocumentInput("BUSINESS_LICENSE", "license.pdf", "hash1"),
                new OnboardingActivities.DocumentInput("TAX_CERTIFICATE", "tax.pdf", "hash2"),
                new OnboardingActivities.DocumentInput("INSURANCE_CERT", "insurance.pdf", "hash3")
        );

        List<Document> documents = activities.createDocuments(onboarding.getId(), inputs);

        assertThat(documents).hasSize(3);
        assertThat(documents).allMatch(d -> d.getOnboardingId().equals(onboarding.getId()));
        assertThat(documents).allMatch(d -> d.getStatus() == Document.DocumentStatus.PENDING);
        
        // Verify event recorded
        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(onboarding.getId());
        assertThat(events).anyMatch(e -> e.getEventType() == OnboardingEvent.EventType.DOCUMENT_CHECK_STARTED);
    }

    @Test
    @Order(3)
    @DisplayName("Should provision resources")
    void shouldProvisionResources() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-provision-test")
                .companyName("Provision Test Vendor")
                .contactEmail("provision@test.com")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();
        onboarding = onboardingRepository.save(onboarding);

        List<ProvisionedResource> resources = activities.provisionResources(onboarding.getId());

        assertThat(resources).hasSize(4); // API_ACCOUNT, DATABASE_INSTANCE, STORAGE_BUCKET, MONITORING_DASHBOARD
        assertThat(resources).allMatch(r -> r.getOnboardingId().equals(onboarding.getId()));
        assertThat(resources).allMatch(r -> r.getStatus() == ProvisionedResource.ResourceStatus.ACTIVE);
        assertThat(resources).allMatch(r -> r.getProvisionedAt() != null);
        
        // Verify events recorded
        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(onboarding.getId());
        assertThat(events).anyMatch(e -> e.getEventType() == OnboardingEvent.EventType.PROVISIONING_STARTED);
        assertThat(events).filteredOn(e -> e.getEventType() == OnboardingEvent.EventType.PROVISIONING_COMPLETED).hasSize(4);
    }

    @Test
    @Order(4)
    @DisplayName("Should compensate resource")
    void shouldCompensateResource() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-compensate-test")
                .companyName("Compensate Test Vendor")
                .contactEmail("compensate@test.com")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();
        onboarding = onboardingRepository.save(onboarding);

        // Provision first
        List<ProvisionedResource> resources = activities.provisionResources(onboarding.getId());
        assertThat(resources).isNotEmpty();

        ProvisionedResource resourceToCompensate = resources.get(0);
        UUID resourceId = resourceToCompensate.getId();

        // Compensate
        activities.compensateResource(resourceId);

        // Verify compensated
        ProvisionedResource compensated = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(compensated.getCompensated()).isTrue();
        assertThat(compensated.getStatus()).isEqualTo(ProvisionedResource.ResourceStatus.COMPENSATED);
        assertThat(compensated.getCompensatedAt()).isNotNull();
    }

    @Test
    @Order(5)
    @DisplayName("Should complete onboarding")
    void shouldCompleteOnboarding() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-complete-test")
                .companyName("Complete Test Vendor")
                .contactEmail("complete@test.com")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();
        onboarding = onboardingRepository.save(onboarding);

        activities.completeOnboarding(onboarding.getId());

        Onboarding completed = onboardingRepository.findById(onboarding.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(Onboarding.OnboardingStatus.ACTIVE);
        assertThat(completed.getCompletedAt()).isNotNull();
        
        // Verify event recorded
        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(onboarding.getId());
        assertThat(events).anyMatch(e -> e.getEventType() == OnboardingEvent.EventType.WORKFLOW_COMPLETED);
    }

    @Test
    @Order(6)
    @DisplayName("Should fail onboarding")
    void shouldFailOnboarding() {
        Onboarding onboarding = Onboarding.builder()
                .externalId("vendor-fail-test")
                .companyName("Fail Test Vendor")
                .contactEmail("fail@test.com")
                .status(Onboarding.OnboardingStatus.RECEIVED)
                .build();
        onboarding = onboardingRepository.save(onboarding);

        activities.failOnboarding(onboarding.getId(), "Test failure reason");

        Onboarding failed = onboardingRepository.findById(onboarding.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(Onboarding.OnboardingStatus.FAILED);
        assertThat(failed.getCompletedAt()).isNotNull();
        
        // Verify event recorded
        List<OnboardingEvent> events = eventRepository.findByOnboardingIdOrderByCreatedAtAsc(onboarding.getId());
        assertThat(events).anyMatch(e -> e.getEventType() == OnboardingEvent.EventType.WORKFLOW_FAILED 
                && e.getReason().contains("Test failure reason"));
    }
}