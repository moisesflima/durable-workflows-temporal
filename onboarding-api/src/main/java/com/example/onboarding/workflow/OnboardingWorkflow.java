package com.example.onboarding.workflow;

import com.example.onboarding.activity.OnboardingActivities;
import com.example.onboarding.api.OnboardingRequest;
import com.example.onboarding.api.OnboardingResponse;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.QueryMethod;
import io.temporal.common.RetryOptions;
import java.time.Duration;
import java.util.List;

@WorkflowInterface
public interface OnboardingWorkflow {

    @WorkflowMethod
    OnboardingResponse execute(OnboardingRequest request);

    @SignalMethod
    void approve(String approver, String reason);

    @SignalMethod
    void reject(String rejector, String reason);

    @SignalMethod
    void cancel(String requester, String reason);

    @QueryMethod
    OnboardingWorkflowState getState();

    @QueryMethod
    List<String> getHistory();
}