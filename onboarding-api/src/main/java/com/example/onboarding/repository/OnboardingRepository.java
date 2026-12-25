package com.example.onboarding.repository;

import com.example.onboarding.domain.Onboarding;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface OnboardingRepository extends JpaRepository<Onboarding, UUID> {

    Optional<Onboarding> findByExternalId(String externalId);

    Optional<Onboarding> findByIdempotencyKey(String idempotencyKey);

    Optional<Onboarding> findByTemporalWorkflowId(String workflowId);

    Page<Onboarding> findByStatus(Onboarding.OnboardingStatus status, Pageable pageable);

    long countByStatus(Onboarding.OnboardingStatus status);
}