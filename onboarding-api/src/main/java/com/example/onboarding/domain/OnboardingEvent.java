package com.example.onboarding.domain;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "onboarding_events")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OnboardingEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "onboarding_id", nullable = false)
    private UUID onboardingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 30)
    private EventType eventType;

    @Column(name = "actor", length = 100)
    private String actor;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "payload", columnDefinition = "jsonb")
    private String payload;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public enum EventType {
        WORKFLOW_STARTED,
        DOCUMENT_CHECK_STARTED,
        DOCUMENT_CHECK_RETRIED,
        DOCUMENT_CHECK_COMPLETED,
        APPROVAL_REQUESTED,
        APPROVED,
        REJECTED,
        PROVISIONING_STARTED,
        PROVISIONING_COMPLETED,
        PROVISIONING_COMPENSATED,
        CANCELLATION_REQUESTED,
        CANCELLED,
        WORKFLOW_COMPLETED,
        WORKFLOW_FAILED,
        WORKFLOW_TIMED_OUT
    }
}