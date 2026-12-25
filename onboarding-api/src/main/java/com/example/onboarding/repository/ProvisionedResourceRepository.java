package com.example.onboarding.repository;

import com.example.onboarding.domain.ProvisionedResource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ProvisionedResourceRepository extends JpaRepository<ProvisionedResource, UUID> {

    List<ProvisionedResource> findByOnboardingId(UUID onboardingId);

    List<ProvisionedResource> findByOnboardingIdAndCompensatedFalse(UUID onboardingId);

    long countByOnboardingIdAndStatus(UUID onboardingId, ProvisionedResource.ResourceStatus status);
}