package com.example.onboarding.activity;

import com.example.onboarding.domain.Document;
import com.example.onboarding.domain.Onboarding;
import com.example.onboarding.domain.ProvisionedResource;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.List;
import java.util.UUID;

@ActivityInterface
public interface OnboardingActivities {

    @ActivityMethod(
        startToCloseTimeoutSeconds = 30,
        retryOptions = @io.temporal.common.RetryOptions(
            maximumAttempts = 3,
            initialIntervalSeconds = 2,
            backoffCoefficient = 2.0
        )
    )
    Onboarding initializeOnboarding(Onboarding onboarding);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 60,
        retryOptions = @io.temporal.common.RetryOptions(
            maximumAttempts = 3,
            initialIntervalSeconds = 5,
            backoffCoefficient = 2.0
        )
    )
    List<Document> createDocuments(UUID onboardingId, List<DocumentInput> documentInputs);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 30,
        retryOptions = @io.temporal.common.RetryOptions(
            maximumAttempts = 3,
            initialIntervalSeconds = 10,
            backoffCoefficient = 2.0,
            maximumIntervalSeconds = 60
        )
    )
    Document checkDocument(UUID documentId);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 60,
        retryOptions = @io.temporal.common.RetryOptions(
            maximumAttempts = 3,
            initialIntervalSeconds = 5,
            backoffCoefficient = 2.0
        )
    )
    List<ProvisionedResource> provisionResources(UUID onboardingId);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 30,
        retryOptions = @io.temporal.common.RetryOptions(
            maximumAttempts = 3,
            initialIntervalSeconds = 5,
            backoffCoefficient = 2.0
        )
    )
    void compensateResource(UUID resourceId);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 10
    )
    void completeOnboarding(UUID onboardingId);

    @ActivityMethod(
        startToCloseTimeoutSeconds = 10
    )
    void failOnboarding(UUID onboardingId, String reason);

    record DocumentInput(String documentType, String fileName, String contentHash) {}
}