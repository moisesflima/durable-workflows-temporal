package com.example.onboarding.repository;

import com.example.onboarding.domain.Document;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface DocumentRepository extends JpaRepository<Document, UUID> {

    List<Document> findByOnboardingId(UUID onboardingId);

    List<Document> findByOnboardingIdAndStatus(UUID onboardingId, Document.DocumentStatus status);

    long countByOnboardingIdAndStatus(UUID onboardingId, Document.DocumentStatus status);
}