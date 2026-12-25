package com.example.onboarding.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Approval or rejection request")
public class ApprovalRequest {

    @NotBlank
    @Size(max = 100)
    @Schema(description = "Identifier of the approver/rejector", example = "admin@company.com")
    private String actor;

    @NotBlank
    @Size(max = 500)
    @Schema(description = "Reason for approval/rejection", example = "All documents verified successfully")
    private String reason;
}