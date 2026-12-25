-- Onboarding API Initial Schema
-- Temporal handles workflow state, this DB is for domain entities and audit trail

CREATE TABLE onboardings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    external_id VARCHAR(100) NOT NULL UNIQUE,
    company_name VARCHAR(200) NOT NULL,
    contact_email VARCHAR(255) NOT NULL,
    contact_name VARCHAR(200),
    status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',
    temporal_workflow_id VARCHAR(100),
    temporal_run_id VARCHAR(100),
    idempotency_key VARCHAR(100) UNIQUE,
    approved_by VARCHAR(100),
    approval_reason VARCHAR(500),
    rejected_by VARCHAR(100),
    rejection_reason VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_onboardings_external_id ON onboardings(external_id);
CREATE INDEX idx_onboardings_status ON onboardings(status);
CREATE INDEX idx_onboardings_temporal_workflow_id ON onboardings(temporal_workflow_id);
CREATE INDEX idx_onboardings_idempotency_key ON onboardings(idempotency_key);
CREATE INDEX idx_onboardings_created_at ON onboardings(created_at);

CREATE TABLE documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    onboarding_id UUID NOT NULL REFERENCES onboardings(id),
    document_type VARCHAR(50) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    content_hash VARCHAR(64),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    check_attempts INTEGER NOT NULL DEFAULT 0,
    last_check_error VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    checked_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_documents_onboarding_id ON documents(onboarding_id);
CREATE INDEX idx_documents_status ON documents(status);

CREATE TABLE onboarding_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    onboarding_id UUID NOT NULL REFERENCES onboardings(id),
    event_type VARCHAR(30) NOT NULL,
    actor VARCHAR(100),
    reason VARCHAR(500),
    payload JSONB,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_onboarding_events_onboarding_id ON onboarding_events(onboarding_id);
CREATE INDEX idx_onboarding_events_created_at ON onboarding_events(created_at);
CREATE INDEX idx_onboarding_events_event_type ON onboarding_events(event_type);

CREATE TABLE provisioned_resources (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    onboarding_id UUID NOT NULL REFERENCES onboardings(id),
    resource_type VARCHAR(50) NOT NULL,
    resource_id VARCHAR(100) NOT NULL,
    resource_name VARCHAR(200),
    status VARCHAR(20) NOT NULL DEFAULT 'PROVISIONING',
    compensated BOOLEAN NOT NULL DEFAULT FALSE,
    compensation_error VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    provisioned_at TIMESTAMP WITH TIME ZONE,
    compensated_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_provisioned_resources_onboarding_id ON provisioned_resources(onboarding_id);
CREATE INDEX idx_provisioned_resources_status ON provisioned_resources(status);
CREATE INDEX idx_provisioned_resources_compensated ON provisioned_resources(compensated);