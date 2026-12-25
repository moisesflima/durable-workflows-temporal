package com.example.onboarding.domain;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "provisioned_resources")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProvisionedResource {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "onboarding_id", nullable = false)
    private UUID onboardingId;

    @Column(name = "resource_type", nullable = false, length = 50)
    private String resourceType;

    @Column(name = "resource_id", nullable = false, length = 100)
    private String resourceId;

    @Column(name = "resource_name", length = 200)
    private String resourceName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ResourceStatus status = ResourceStatus.PROVISIONING;

    @Column(name = "compensated", nullable = false)
    private Boolean compensated = false;

    @Column(name = "compensation_error", length = 500)
    private String compensationError;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "provisioned_at")
    private Instant provisionedAt;

    @Column(name = "compensated_at")
    private Instant compensatedAt;

    @Version
    private Long version;

    public enum ResourceStatus {
        PROVISIONING,
        ACTIVE,
        COMPENSATING,
        COMPENSATED,
        COMPENSATION_FAILED
    }
}