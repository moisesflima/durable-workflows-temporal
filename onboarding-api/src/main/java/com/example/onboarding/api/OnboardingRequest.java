package com.example.onboarding.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Request to start an onboarding workflow")
public class OnboardingRequest {

    @NotBlank
    @Size(max = 100)
    @Schema(description = "External unique identifier for idempotency", example = "vendor-12345")
    private String externalId;

    @NotBlank
    @Size(max = 200)
    @Schema(description = "Company name", example = "Acme Corporation")
    private String companyName;

    @Email
    @NotBlank
    @Size(max = 255)
    @Schema(description = "Contact email", example = "contact@acme.com")
    private String contactEmail;

    @Size(max = 200)
    @Schema(description = "Contact person name", example = "John Smith")
    private String contactName;

    @NotNull
    @Size(min = 1)
    @Schema(description = "List of documents to verify")
    private List<DocumentInput> documents;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "Document input for verification")
    public static class DocumentInput {
        @NotBlank
        @Size(max = 50)
        @Schema(description = "Type of document", example = "BUSINESS_LICENSE")
        private String documentType;

        @NotBlank
        @Size(max = 255)
        @Schema(description = "Original file name", example = "license.pdf")
        private String fileName;

        @Size(max = 64)
        @Schema(description = "SHA-256 hash of document content", example = "a1b2c3d4...")
        private String contentHash;
    }
}