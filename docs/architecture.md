# Architecture Documentation

## System Context (C4 Level 1)

```mermaid
C4Context
title System Context - Durable Workflows with Temporal

Person(vendor, "Vendor", "B2B vendor submitting onboarding request")
Person(admin, "Administrator", "Reviews and approves/rejects onboarding")
Person(system, "Internal Systems", "Provisioning targets (simulated)")

System_Boundary(onboarding, "Onboarding System") {
    System(api, "Onboarding API", "REST API for workflow management")
    System(worker, "Onboarding Worker", "Executes workflow activities")
    System(temporal, "Temporal Server", "Workflow orchestration engine")
    System(db, "PostgreSQL", "Domain entities & audit trail")
}

Rel(vendor, api, "HTTPS/REST", "Submit onboarding, check status")
Rel(admin, api, "HTTPS/REST", "Approve/reject/cancel onboarding")
Rel(api, temporal, "gRPC", "Start workflow, send signals, query state")
Rel(worker, temporal, "gRPC", "Poll tasks, execute activities")
Rel(worker, db, "JDBC", "Persist domain entities & events")
Rel(api, db, "JDBC", "Read domain entities & events")
```

## Container Diagram (C4 Level 2)

```mermaid
C4Container
title Container Diagram - Durable Workflows with Temporal

Container(api, "Onboarding API", "Spring Boot 3.2, Java 21", "REST endpoints, workflow client")
Container(worker, "Onboarding Worker", "Spring Boot 3.2, Java 21", "Workflow & activity implementations")
Container(temporal, "Temporal Server", "Go, PostgreSQL", "Workflow execution, persistence, UI")
Container(db, "PostgreSQL 16", "PostgreSQL", "Onboardings, documents, resources, events")
Container(ui, "Temporal Web UI", "React", "Workflow visualization & debugging")

Rel(api, temporal, "gRPC", "WorkflowClient: start, signal, query")
Rel(worker, temporal, "gRPC", "Worker: poll, execute, complete")
Rel(worker, db, "JDBC/Hibernate", "Domain persistence")
Rel(api, db, "JDBC/Hibernate", "Query & audit trail")
Rel(ui, temporal, "gRPC", "Workflow visibility")
```

## Component Diagram - Onboarding Worker (C4 Level 3)

```mermaid
C4Component
title Component Diagram - Onboarding Worker

Container_Boundary(worker, "Onboarding Worker") {
    Component(wfImpl, "OnboardingWorkflowImpl", "Temporal Workflow", "Orchestrates onboarding process")
    Component(actImpl, "OnboardingActivitiesImpl", "Temporal Activities", "Executes side effects")
    Component(onbRepo, "OnboardingRepository", "Spring Data JPA", "Onboarding persistence")
    Component(docRepo, "DocumentRepository", "Spring Data JPA", "Document persistence")
    Component(resRepo, "ProvisionedResourceRepository", "Spring Data JPA", "Resource persistence")
    Component(evtRepo, "OnboardingEventRepository", "Spring Data JPA", "Audit trail persistence")
}

ContainerDb(db, "PostgreSQL", "PostgreSQL 16", "Domain tables")

Rel(wfImpl, actImpl, "Activity calls", "initialize, createDocuments, checkDocument, provisionResources, compensateResource, completeOnboarding, failOnboarding")
Rel(actImpl, onbRepo, "JPA", "Onboarding CRUD")
Rel(actImpl, docRepo, "JPA", "Document CRUD")
Rel(actImpl, resRepo, "JPA", "Resource CRUD")
Rel(actImpl, evtRepo, "JPA", "Event persistence")
Rel(actImpl, db, "JDBC", "Transactional writes")
```

## Sequence Diagrams

### Onboarding Workflow - Happy Path

```mermaid
sequenceDiagram
    participant Vendor
    participant API
    participant Temporal
    participant Worker
    participant DB
    participant Admin

    Vendor->>API: POST /api/onboardings {externalId, companyName, documents}
    API->>DB: INSERT onboarding (status=RECEIVED)
    API->>Temporal: WorkflowClient.start(OnboardingWorkflow.execute)
    Temporal->>Worker: Schedule workflow task
    Worker->>Worker: Execute workflow (deterministic)
    Worker->>DB: Activity: initializeOnboarding
    Worker->>DB: Activity: createDocuments
    Worker->>DB: Activity: checkDocument (x3, with retries)
    Worker->>DB: Activity: verifyDocuments
    Worker->>Temporal: Workflow state: AWAITING_APPROVAL
    API->>Vendor: 202 Accepted {onboardingId, workflowId}

    Admin->>API: POST /api/onboardings/{id}/approve {actor, reason}
    API->>Temporal: WorkflowClient.signal(approve)
    Temporal->>Worker: Deliver signal
    Worker->>Worker: Resume workflow (approvalReceived=true)
    Worker->>DB: Activity: provisionResources (x4)
    Worker->>DB: Activity: completeOnboarding
    Worker->>Temporal: Workflow completed (status=ACTIVE)
    API->>Admin: 200 OK
```

### Document Check with Retries

```mermaid
sequenceDiagram
    participant Worker
    participant Activity
    participant DB

    Worker->>Activity: checkDocument(docId)
    Activity->>DB: UPDATE document SET status=CHECKING, attempts=1
    
    alt Transient Failure (attempt 1)
        Activity->>DB: UPDATE document SET last_check_error=...
        Activity-->>Worker: Throw RetryableException
        Temporal->>Worker: Retry after backoff (2s, 4s, 8s)
        Worker->>Activity: checkDocument(docId) [retry 1]
        Activity->>DB: UPDATE document SET attempts=2
    end
    
    alt Transient Failure (attempt 2)
        Activity->>DB: UPDATE document SET last_check_error=...
        Activity-->>Worker: Throw RetryableException
        Temporal->>Worker: Retry after backoff
        Worker->>Activity: checkDocument(docId) [retry 2]
        Activity->>DB: UPDATE document SET attempts=3
    end
    
    alt Success (attempt 3)
        Activity->>DB: UPDATE document SET status=VALID, checked_at=now
        Activity-->>Worker: Return Document(VALID)
    else Permanent Failure
        Activity->>DB: UPDATE document SET status=INVALID, last_check_error=...
        Activity-->>Worker: Return Document(INVALID)
    end
```

### Cancellation with Compensation

```mermaid
sequenceDiagram
    participant Vendor
    participant API
    participant Temporal
    participant Worker
    participant DB

    Vendor->>API: POST /api/onboardings/{id}/cancel {actor, reason}
    API->>Temporal: WorkflowClient.signal(cancel)
    Temporal->>Worker: Deliver cancellation signal
    Worker->>Worker: cancellationReceived=true
    Worker->>Worker: Execute compensation logic
    
    loop For each provisioned resource
        Worker->>Activity: compensateResource(resourceId)
        Activity->>DB: UPDATE resource SET status=COMPENSATING
        alt Compensation Success
            Activity->>DB: UPDATE resource SET status=COMPENSATED, compensated=true
        else Compensation Failure
            Activity->>DB: UPDATE resource SET status=COMPENSATION_FAILED, error=...
            Activity-->>Worker: Throw (retryable)
        end
    end
    
    Worker->>DB: Activity: failOnboarding
    Worker->>Temporal: Workflow completed (status=CANCELLED)
```

### Approval Timeout (Virtual Time in Tests)

```mermaid
sequenceDiagram
    participant Test
    participant Worker
    participant Temporal

    Test->>Worker: Start workflow
    Worker->>Temporal: Workflow reaches AWAITING_APPROVAL
    Worker->>Temporal: Workflow.sleep(24h) [timer started]
    
    Note over Test: testEnv.sleep(25h) - Virtual time advance
    
    Temporal->>Worker: Timer fired (24h elapsed)
    Worker->>Worker: Timeout handler executes
    Worker->>Activity: failOnboarding("Approval timeout")
    Worker->>Temporal: Workflow completed (status=FAILED)
```

## Data Model

```mermaid
erDiagram
    ONBOARDINGS ||--o{ DOCUMENTS : has
    ONBOARDINGS ||--o{ ONBOARDING_EVENTS : generates
    ONBOARDINGS ||--o{ PROVISIONED_RESOURCES : provisions
    
    ONBOARDINGS {
        uuid id PK
        string external_id UK
        string company_name
        string contact_email
        string status
        string temporal_workflow_id
        string temporal_run_id
        string idempotency_key UK
        timestamp created_at
        timestamp completed_at
    }
    
    DOCUMENTS {
        uuid id PK
        uuid onboarding_id FK
        string document_type
        string file_name
        string status
        int check_attempts
        timestamp checked_at
    }
    
    ONBOARDING_EVENTS {
        uuid id PK
        uuid onboarding_id FK
        string event_type
        string actor
        string reason
        jsonb payload
        timestamp created_at
    }
    
    PROVISIONED_RESOURCES {
        uuid id PK
        uuid onboarding_id FK
        string resource_type
        string resource_id
        string status
        boolean compensated
        timestamp provisioned_at
        timestamp compensated_at
    }
```

## Deployment Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                    Docker Network (onboarding-temporal-network) │
├─────────────┬─────────────┬─────────────┬─────────────┬─────────┤
│  API:8080   │ Worker:8081 │ Temporal    │ Temporal UI │ Postgres│
│  (Spring)   │  (Spring)   │ :7233 (Go)  │ :8088 (UI)  │ :5432   │
├─────────────┼─────────────┼─────────────┼─────────────┼─────────┤
│             │             │ Temporal PG │             │         │
│             │             │ :5433       │             │         │
└─────────────┴─────────────┴─────────────┴─────────────┴─────────┘
```

## Temporal Configuration

### Task Queue
- **onboarding-task-queue**: Main task queue for workflow and activity tasks
- Separate queues can be used for different activity types if needed

### Retry Policies
```java
// Document check: 3 attempts, exponential backoff (2s, 4s, 8s)
RetryOptions.newBuilder()
    .setMaximumAttempts(3)
    .setInitialInterval(Duration.ofSeconds(2))
    .setBackoffCoefficient(2.0)
    .setMaximumInterval(Duration.ofSeconds(60))
    .build()

// Provisioning: 3 attempts, 5s initial
RetryOptions.newBuilder()
    .setMaximumAttempts(3)
    .setInitialInterval(Duration.ofSeconds(5))
    .setBackoffCoefficient(2.0)
    .build()
```

### Timeouts
- **Workflow execution**: No timeout (can run indefinitely)
- **Activity start-to-close**: 60s default, 30s for simple ops
- **Signal handling**: Immediate (no timeout)

## Observability

### Temporal Metrics
- Workflow execution latency (p50, p95, p99)
- Activity execution latency
- Task queue backlog
- Worker poll success rate
- History size per workflow

### Business Metrics
- Onboarding throughput (started/completed/failed per hour)
- Average time to approval
- Document verification success rate
- Provisioning success rate
- Compensation trigger rate

### Logging
- Correlation IDs propagated through workflow/activity
- Structured logging with workflow ID, run ID, activity ID
- Audit trail in `onboarding_events` table

### Tracing
- OpenTelemetry integration with Temporal
- Trace context propagated across workflow/activity boundaries
- Temporal Web UI shows complete execution timeline

## Failure Scenarios & Handling

| Scenario | Detection | Recovery |
|----------|-----------|----------|
| Worker crash mid-workflow | Temporal detects via heartbeat | Workflow replayed on another worker |
| Activity transient failure | Exception thrown | Automatic retry with backoff |
| Activity permanent failure | Non-retryable exception | Workflow fails, alert triggered |
| Approval timeout | Timer fires after 24h | Workflow transitions to FAILED |
| Resource compensation failure | Exception in compensateResource | Retry compensation, alert if persistent |
| Temporal server restart | All workers reconnect | Workflows continue from history |
| Database connection loss | Activity fails | Retry with backoff, circuit breaker |

## Security Considerations

- **API**: JWT/OAuth2 for production (demo uses header-based auth)
- **Temporal**: mTLS for production, authentication via API keys
- **Database**: TLS, least-privilege users, no public exposure
- **Idempotency**: `Idempotency-Key` header prevents duplicate workflows
- **Audit trail**: All state changes recorded in `onboarding_events`

## Scalability

- **Workers**: Horizontal scaling via additional worker containers
- **Task queue**: Partitioned by Temporal automatically
- **Activities**: Can use separate task queues for different throughput needs
- **Database**: Read replicas for query-heavy operations