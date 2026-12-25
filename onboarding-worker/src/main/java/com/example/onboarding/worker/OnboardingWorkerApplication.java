package com.example.onboarding.worker;

import io.temporal.spring.boot.WorkflowImpl;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;

@SpringBootApplication
@ComponentScan(basePackages = "com.example.onboarding")
@WorkflowImpl(workflowClasses = OnboardingWorkflowImpl.class)
public class OnboardingWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(OnboardingWorkerApplication.class, args);
    }
}