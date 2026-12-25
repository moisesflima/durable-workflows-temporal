package com.example.onboarding.activity;

import com.example.onboarding.domain.Document;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.ProvisionedResource;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.repository.DocumentRepository;
import com.example.onboarding.repository.ProvisionedResourceRepository;
import com.example.onboarding.repository.OnboardingEventRepository;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class OnboardingActivitiesImpl implements OnboardingActivities {

    private static final Logger log = LoggerFactory.getLogger(OnboardingActivitiesImpl.class);
    private static final Random random = new Random();

    @Autowired
    private OnboardingRepository onboardingRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ProvisionedResourceRepository resourceRepository;

    @Autowired
    private OnboardingEventRepository eventRepository;

    @Override
    @Transactional
    public Onboarding initializeOnboarding(Onboarding onboarding) {
        log.info("Initializing onboarding: {}", onboarding.getExternalId());
        
        // In a real scenario, this would be a database write
        // Here we just return the onboarding with an ID if not set
        if (onboarding.getId() == null) {
            onboarding = onboardingRepository.save(onboarding);
        }
        
        recordEvent(onboarding.getId(), OnboardingEvent.EventType.WORKFLOW_STARTED, "system", "Onboarding initialized", null);
        
        return onboarding;
    }

    @Override
    @Transactional
    public List<Document> createDocuments(UUID onboardingId, List<DocumentInput> documentInputs) {
        log.info("Creating {} documents for onboarding: {}", documentInputs.size(), onboardingId);
        
        List<Document> documents = documentInputs.stream().map(input -> 
            Document.builder()
                    .onboardingId(onboardingId)
                    .documentType(input.documentType())
                    .fileName(input.fileName())
                    .contentHash(input.contentHash())
                    .status(Document.DocumentStatus.PENDING)
                    .checkAttempts(0)
                    .build()
        ).collect(Collectors.toList());
        
        documents = documentRepository.saveAll(documents);
        
        recordEvent(onboardingId, OnboardingEvent.EventType.DOCUMENT_CHECK_STARTED, "system", 
                "Created " + documents.size() + " documents for verification", null);
        
        return documents;
    }

    @Override
    @Transactional
    public Document checkDocument(UUID documentId) {
        ActivityExecutionContext context = Activity.getExecutionContext();
        int attempt = context.getInfo().getAttempt() - 1; // 0-based
        
        log.info("Checking document: {} (attempt {})", documentId, attempt + 1);
        
        Document document = documentRepository.findById(documentId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        
        document.setStatus(Document.DocumentStatus.CHECKING);
        document.setCheckAttempts(document.getCheckAttempts() + 1);
        document = documentRepository.save(document);
        
        recordEvent(document.getOnboardingId(), OnboardingEvent.EventType.DOCUMENT_CHECK_RETRIED, "system", 
                "Check attempt " + document.getCheckAttempts() + " for " + document.getDocumentType(), null);
        
        // Simulate transient failures for first 2 attempts
        if (attempt < 2 && random.nextDouble() < 0.7) { // 70% chance of transient failure
            String error = "Transient verification error (simulated)";
            document.setLastCheckError(error);
            document = documentRepository.save(document);
            
            log.warn("Document check failed transiently: {} - {}", documentId, error);
            
            // Throw retryable exception
            throw new RuntimeException("Transient verification failure: " + error);
        }
        
        // Simulate final success/failure
        boolean valid = random.nextDouble() < 0.9; // 90% success rate
        
        if (valid) {
            document.setStatus(Document.DocumentStatus.VALID);
            document.setCheckedAt(Instant.now());
            document = documentRepository.save(document);
            
            recordEvent(document.getOnboardingId(), OnboardingEvent.EventType.DOCUMENT_CHECK_COMPLETED, "system", 
                    "Document " + document.getDocumentType() + " verified successfully", null);
            
            log.info("Document verified successfully: {}", documentId);
        } else {
            document.setStatus(Document.DocumentStatus.INVALID);
            document.setLastCheckError("Document validation failed: invalid format or expired");
            document.setCheckedAt(Instant.now());
            document = documentRepository.save(document);
            
            recordEvent(document.getOnboardingId(), OnboardingEvent.EventType.DOCUMENT_CHECK_COMPLETED, "system", 
                    "Document " + document.getDocumentType() + " failed validation", null);
            
            log.warn("Document validation failed: {}", documentId);
        }
        
        return document;
    }

    @Override
    @Transactional
    public List<ProvisionedResource> provisionResources(UUID onboardingId) {
        log.info("Provisioning resources for onboarding: {}", onboardingId);
        
        // Simulate provisioning different resource types
        String[] resourceTypes = {"API_ACCOUNT", "DATABASE_INSTANCE", "STORAGE_BUCKET", "MONITORING_DASHBOARD"};
        List<ProvisionedResource> resources = new java.util.ArrayList<>();
        
        for (String type : resourceTypes) {
            String resourceId = type.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8);
            
            ProvisionedResource resource = ProvisionedResource.builder()
                    .onboardingId(onboardingId)
                    .resourceType(type)
                    .resourceId(resourceId)
                    .resourceName(type.replace("_", " ") + " for " + onboardingId)
                    .status(ProvisionedResource.ResourceStatus.PROVISIONING)
                    .compensated(false)
                    .build();
            
            resources.add(resource);
        }
        
        resources = resourceRepository.saveAll(resources);
        
        // Simulate provisioning delay and success
        for (ProvisionedResource resource : resources) {
            try {
                Thread.sleep(100 + random.nextInt(200)); // Simulate provisioning time
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            
            resource.setStatus(ProvisionedResource.ResourceStatus.ACTIVE);
            resource.setProvisionedAt(Instant.now());
            resourceRepository.save(resource);
            
            recordEvent(onboardingId, OnboardingEvent.EventType.PROVISIONING_COMPLETED, "system", 
                    "Provisioned " + resource.getResourceType() + " (" + resource.getResourceId() + ")", null);
        }
        
        log.info("Provisioned {} resources for onboarding: {}", resources.size(), onboardingId);
        
        return resources;
    }

    @Override
    @Transactional
    public void compensateResource(UUID resourceId) {
        log.info("Compensating resource: {}", resourceId);
        
        ProvisionedResource resource = resourceRepository.findById(resourceId)
                .orElseThrow(() -> new IllegalArgumentException("Resource not found: " + resourceId));
        
        if (resource.getCompensated()) {
            log.info("Resource already compensated: {}", resourceId);
            return;
        }
        
        resource.setStatus(ProvisionedResource.ResourceStatus.COMPENSATING);
        resourceRepository.save(resource);
        
        // Simulate compensation (deletion/cleanup)
        try {
            Thread.sleep(50 + random.nextInt(100));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        // Simulate occasional compensation failure
        if (random.nextDouble() < 0.1) { // 10% failure rate
            resource.setStatus(ProvisionedResource.ResourceStatus.COMPENSATION_FAILED);
            resource.setCompensationError("Simulated compensation failure");
            resourceRepository.save(resource);
            
            log.error("Compensation failed for resource: {}", resourceId);
            throw new RuntimeException("Compensation failed: " + resource.getCompensationError());
        }
        
        resource.setStatus(ProvisionedResource.ResourceStatus.COMPENSATED);
        resource.setCompensated(true);
        resource.setCompensatedAt(Instant.now());
        resourceRepository.save(resource);
        
        log.info("Resource compensated successfully: {}", resourceId);
    }

    @Override
    @Transactional
    public void completeOnboarding(UUID onboardingId) {
        log.info("Completing onboarding: {}", onboardingId);
        
        Onboarding onboarding = onboardingRepository.findById(onboardingId)
                .orElseThrow(() -> new IllegalArgumentException("Onboarding not found: " + onboardingId));
        
        onboarding.setStatus(Onboarding.OnboardingStatus.ACTIVE);
        onboarding.setCompletedAt(Instant.now());
        onboardingRepository.save(onboarding);
        
        recordEvent(onboardingId, OnboardingEvent.EventType.WORKFLOW_COMPLETED, "system", "Onboarding completed successfully", null);
    }

    @Override
    @Transactional
    public void failOnboarding(UUID onboardingId, String reason) {
        log.info("Failing onboarding: {} - {}", onboardingId, reason);
        
        Onboarding onboarding = onboardingRepository.findById(onboardingId)
                .orElseThrow(() -> new IllegalArgumentException("Onboarding not found: " + onboardingId));
        
        onboarding.setStatus(Onboarding.OnboardingStatus.FAILED);
        onboarding.setCompletedAt(Instant.now());
        onboardingRepository.save(onboarding);
        
        recordEvent(onboardingId, OnboardingEvent.EventType.WORKFLOW_FAILED, "system", reason, null);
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
}