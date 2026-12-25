package com.example.onboarding;

import com.example.onboarding.api.OnboardingRequest;
import com.example.onboarding.api.OnboardingResponse;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.repository.OnboardingRepository;
import com.example.onboarding.workflow.OnboardingWorkflow;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OnboardingApiTest {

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
    MockMvc mockMvc;

    @Autowired
    OnboardingRepository onboardingRepository;

    @Autowired
    WorkflowClient workflowClient;

    @Test
    @Order(1)
    @DisplayName("Should start onboarding workflow")
    void shouldStartOnboardingWorkflow() throws Exception {
        String requestBody = """
                {
                    "externalId": "vendor-test-001",
                    "companyName": "Test Vendor Inc",
                    "contactEmail": "contact@testvendor.com",
                    "contactName": "John Doe",
                    "documents": [
                        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"},
                        {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "def456"}
                    ]
                }
                """;

        mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-test-001")
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.externalId", is("vendor-test-001")))
                .andExpect(jsonPath("$.companyName", is("Test Vendor Inc")))
                .andExpect(jsonPath("$.status", is("RECEIVED")))
                .andExpect(jsonPath("$.temporalWorkflowId", notNullValue()))
                .andExpect(jsonPath("$.temporalRunId", notNullValue()));
    }

    @Test
    @Order(2)
    @DisplayName("Should reject duplicate idempotency key")
    void shouldRejectDuplicateIdempotencyKey() throws Exception {
        String requestBody = """
                {
                    "externalId": "vendor-test-002",
                    "companyName": "Another Vendor",
                    "contactEmail": "contact@anothervendor.com",
                    "documents": [
                        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"}
                    ]
                }
                """;

        // First request
        mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-duplicate-test")
                        .content(requestBody))
                .andExpect(status().isAccepted());

        // Second request with same idempotency key
        mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-duplicate-test")
                        .content(requestBody))
                .andExpect(status().isConflict());
    }

    @Test
    @Order(3)
    @DisplayName("Should reject duplicate external ID")
    void shouldRejectDuplicateExternalId() throws Exception {
        String requestBody = """
                {
                    "externalId": "vendor-test-003",
                    "companyName": "Vendor Three",
                    "contactEmail": "contact@vendor3.com",
                    "documents": [
                        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"}
                    ]
                }
                """;

        // First request
        mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-ext-001")
                        .content(requestBody))
                .andExpect(status().isAccepted());

        // Second request with same external ID but different idempotency key
        mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-ext-002")
                        .content(requestBody))
                .andExpect(status().isConflict());
    }

    @Test
    @Order(4)
    @DisplayName("Should get onboarding details")
    void shouldGetOnboardingDetails() throws Exception {
        // Create onboarding first
        String requestBody = """
                {
                    "externalId": "vendor-test-004",
                    "companyName": "Vendor Four",
                    "contactEmail": "contact@vendor4.com",
                    "documents": [
                        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"}
                    ]
                }
                """;

        String response = mockMvc.perform(post("/api/onboardings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-get-001")
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        UUID onboardingId = UUID.fromString(
                response.substring(response.indexOf("\"onboardingId\":\"") + 16, 
                        response.indexOf("\"onboardingId\":\"") + 52)
        );

        // Get details
        mockMvc.perform(get("/api/onboardings/{id}", onboardingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingId", is(onboardingId.toString())))
                .andExpect(jsonPath("$.externalId", is("vendor-test-004")))
                .andExpect(jsonPath("$.history", notNullValue()));
    }

    @Test
    @Order(5)
    @DisplayName("Should list onboardings with pagination")
    void shouldListOnboardingsWithPagination() throws Exception {
        mockMvc.perform(get("/api/onboardings")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(greaterThanOrEqualTo(1))))
                .andExpect(jsonPath("$.totalElements", greaterThanOrEqualTo(1)));
    }

    @Test
    @Order(6)
    @DisplayName("Should filter onboardings by status")
    void shouldFilterOnboardingsByStatus() throws Exception {
        mockMvc.perform(get("/api/onboardings")
                        .param("status", "RECEIVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].status", everyItem(is("RECEIVED"))));
    }
}