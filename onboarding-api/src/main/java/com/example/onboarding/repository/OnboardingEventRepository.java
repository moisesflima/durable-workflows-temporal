package com.example.onboarding.repository;

import com.example.onboarding.domain.OnboardingEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface OnboardingEventRepository extends JpaRepository<OnboardingEvent, UUID> {

    List<OnboardingEvent> findByOnboardingIdOrderByCreatedAtAsc(UUID onboardingId);

    Page<OnboardingEvent> findByOnboardingId(UUID onboardingId, Pageable pageable);
}