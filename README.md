# Durable Workflows with Temporal

> **Resumable customer onboarding with durable timers, approval signals, retries, cancellation and compensating activities.**

## Problem Statement

Long-running business processes like B2B vendor onboarding require:
- **Durability**: Process must survive worker crashes, deployments, infrastructure failures
- **Human-in-the-loop**: Approval steps that can take days
- **Reliability**: Transient failures (network, external APIs) must not lose progress
- **Compensation**: Cancellations must clean up provisioned resources
- **Observability**: Complete audit trail of every decision and action

Traditional queue-based sagas require manual state management, custom retry logic, and complex compensation handling. This POC demonstrates how **Temporal's durable execution** model solves these challenges with code-as-workflow simplicity.

## Architecture at a Glance

```
┌─────────────────────────────────────────────────────────────────┐
│                    Onboarding API (Spring Boot)                 │
│  REST endpoints: start workflow, query state, approve/reject   │
└────────────────────────────┬────────────────────────────────────┘
                             │ gRPC (WorkflowClient)
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│                    Temporal Server (Go + PostgreSQL)            │
│  Workflow execution, persistence, timers, signals, Web UI      │
└────────────────────────────┬────────────────────────────────────┘
                             │ gRPC (Worker)
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│              Onboarding Worker (Spring Boot)                    │
│  • OnboardingWorkflowImpl - deterministic orchestration        │
│  • OnboardingActivitiesImpl - side effects (DB, external APIs) │
└────────────────────────────┬────────────────────────────────────┘
                             │ JDBC
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│              PostgreSQL (Domain + Audit Trail)                  │
│  onboardings, documents, provisioned_resources, onboarding_events│
└─────────────────────────────────────────────────────────────────┘
```

## Workflow Flow

```mermaid
flowchart TD
    A[Start Onboarding] --> B[Initialize Record]
    B --> C[Create Documents]
    C --> D[Check Documents<br/>with Retries]
    D --> E{All Valid?}
    E -->|No| F[Fail Workflow]
    E -->|Yes| G[Await Human Approval<br/>(Signal, 24h timeout)]
    G --> H{Approved?}
    H -->|Rejected| I[Fail Workflow]
    H -->|Cancelled| J[Compensate Resources]
    H -->|Approved| K[Provision Resources]
    K --> L[Complete Onboarding]
    J --> M[Cancel Workflow]
    F --> N[Status: FAILED]
    I --> N
    M --> O[Status: CANCELLED]
    L --> P[Status: ACTIVE]
```

## Key Capabilities Demonstrated

- ✅ **Durable Timers**: 24-hour approval timeout (tested with virtual time skipping)
- ✅ **Signals/Updates**: Human approval, rejection, cancellation via REST
- ✅ **Activity Retries**: Exponential backoff for transient document verification failures
- ✅ **Idempotency**: `Idempotency-Key` header prevents duplicate workflows
- ✅ **Compensation**: Cancellation triggers resource deprovisioning with retry
- ✅ **Audit Trail**: Complete event history in `onboarding_events` table
- ✅ **Testing**: `TestWorkflowEnvironment` with virtual time for fast tests
- ✅ **Observability**: Temporal Web UI for workflow visualization

## Trade-offs and ADRs

| ADR | Decision | Rationale |
|-----|----------|-----------|
| [001](docs/adr/001-temporal-vs-queue-saga.md) | Temporal over Queue-based Saga | Built-in durability, signals, retries, testing |
| [002](docs/adr/002-determinism-and-side-effects.md) | Strict workflow/activity separation | Deterministic replay, safe side effects |
| [003](docs/adr/003-workflow-versioning.md) | Temporal versioning with `getVersion()` | Safe deployments, in-flight workflow continuity |

## Quick Start

### Prerequisites

- Java 21
- Maven 3.9+
- Docker & Docker Compose v2
- 4GB+ RAM for containers

### Start the Demo

```bash
# Clone and enter
git clone <this-repo>
cd durable-workflows-temporal

# Start all services (PostgreSQL, Temporal, API, Worker)
docker-compose up -d

# Wait for health checks (30-60s)
docker-compose ps

# Run automated demo
chmod +x scripts/demo.sh
./scripts/demo.sh
```

### Manual Testing

```bash
# Start onboarding workflow
curl -X POST http://localhost:8080/api/onboardings \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-test-001" \
  -d '{
    "externalId": "vendor-001",
    "companyName": "Acme Corp",
    "contactEmail": "contact@acme.com",
    "documents": [
      {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"},
      {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "def456"}
    ]
  }'

# Check status (should be AWAITING_APPROVAL)
curl http://localhost:8080/api/onboardings/{onboardingId}

# Approve
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/approve \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "All documents verified"}'

# Or reject
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/reject \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "Invalid license"}'

# Or cancel (triggers compensation)
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/cancel \
  -H "Content-Type: application/json" \
  -d '{"actor": "vendor@acme.com", "reason": "Withdrew application"}'
```

### Temporal Web UI

Open `http://localhost:8088` to visualize workflow execution:
- Search by workflow ID
- View execution timeline
- Inspect stack traces
- See activity retries and durations

## Failure Lab

### Scenario 1: Transient Document Verification Failure

```bash
# Activity configured to fail first 2 attempts (70% chance)
# Check attempts in database:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT document_type, status, check_attempts, last_check_error 
FROM documents WHERE onboarding_id = '<id>';
"
# Expected: check_attempts = 3, status = VALID (after retries)
```

### Scenario 2: Worker Crash Recovery

```bash
# 1. Start workflow
# 2. Crash worker mid-execution
docker-compose stop onboarding-worker

# 3. Wait 30s for Temporal detection
# 4. Restart worker
docker-compose start onboarding-worker

# 5. Workflow resumes automatically - zero data loss
# Verify in Temporal UI: continued execution
```

### Scenario 3: Approval Timeout (Virtual Time)

```bash
# In tests: testEnv.sleep(Duration.ofHours(25)) skips 24h timer
cd onboarding-worker && ../mvnw test -Dtest=OnboardingWorkflowTest#shouldHandleActivityRetriesWithVirtualTime

# In production: workflow transitions to FAILED after 24h
```

### Scenario 4: Cancellation with Compensation

```bash
# Cancel after resources provisioned
curl -X POST http://localhost:8080/api/onboardings/{id}/cancel \
  -H "Content-Type: application/json" \
  -d '{"actor": "vendor@test.com", "reason": "Withdrew"}'

# Check compensation:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT resource_type, status, compensated FROM provisioned_resources WHERE onboarding_id = '<id>';
"
# Expected: ACTIVE -> COMPENSATING -> COMPENSATED
```

## Testing and Quality

| Layer | Tool | Coverage |
|-------|------|----------|
| Unit | JUnit 5, Mockito | Activity logic |
| Workflow | `TestWorkflowEnvironment` | Time skipping, signals, retries |
| Integration | Testcontainers (PostgreSQL) | Activity DB operations |
| Static Analysis | SpotBugs, Checkstyle | Code quality |
| Security | OWASP Dependency Check | Vulnerabilities |

### CI Pipeline

```yaml
# .github/workflows/ci.yml
- Build & Test (API + Worker)
- Workflow Tests with virtual time skipping
- Activity Tests with Testcontainers
- Static Analysis
- Docker Build Verification
- Dependency Check
```

## API and Contracts

### OpenAPI Specs

- API: `http://localhost:8080/swagger-ui.html`
- Worker: `http://localhost:8081/swagger-ui.html` (actuator only)

### Key Endpoints

```bash
# Workflow management
POST   /api/onboardings                    # Start workflow (202 Accepted)
GET    /api/onboardings/{id}               # Get details + history
GET    /api/onboardings                    # List with pagination/filter
GET    /api/onboardings/{id}/events        # Audit trail

# Human signals
POST   /api/onboardings/{id}/approve       # Approve workflow
POST   /api/onboardings/{id}/reject        # Reject workflow
POST   /api/onboardings/{id}/cancel        # Cancel + compensate

# Idempotency
Header: Idempotency-Key: <unique-key>      # Prevents duplicates
```

### Example Requests

```bash
# Start onboarding
curl -X POST http://localhost:8080/api/onboardings \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-unique-123" \
  -d '{
    "externalId": "vendor-123",
    "companyName": "Acme Corp",
    "contactEmail": "contact@acme.com",
    "documents": [
      {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "sha256..."},
      {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "sha256..."}
    ]
  }'

# Approve
curl -X POST http://localhost:8080/api/onboardings/{id}/approve \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "Verified"}'
```

## Known Limitations and Next Steps

### Current Limitations

1. **Simulated Activities**: Document check, provisioning are simulated (random success/failure)
2. **No Real Auth**: API uses header-based actor identification
3. **Single Task Queue**: No priority separation for different activity types
4. **No Metrics Export**: Prometheus metrics not configured in demo
5. **Temporal Auto-Setup**: Development-only Temporal deployment

### Future Enhancements

- [ ] Real document verification (OCR, external APIs)
- [ ] OAuth2/OIDC authentication
- [ ] Prometheus/Grafana metrics dashboards
- [ ] Multi-region Temporal deployment
- [ ] Workflow update API for in-flight migrations
- [ ] Priority task queues for SLA differentiation
- [ ] Real provisioning integrations (AWS, Kubernetes, etc.)

## Project Structure

```
durable-workflows-temporal/
├── onboarding-api/           # REST API + Workflow Client
│   ├── src/main/java/...
│   │   ├── api/              # Controllers, DTOs
│   │   ├── domain/           # JPA entities
│   │   ├── workflow/         # Workflow interface
│   │   ├── activity/         # Activity interface
│   │   └── repository/       # JPA repositories
│   ├── src/test/...          # API integration tests
│   └── Dockerfile
├── onboarding-worker/        # Temporal Worker
│   ├── src/main/java/...
│   │   ├── worker/           # Workflow implementation
│   │   └── activity/         # Activity implementations
│   ├── src/test/...          # Workflow + Activity tests
│   └── Dockerfile
├── docs/
│   ├── architecture.md       # C4 + sequence diagrams
│   ├── adr/                  # Architecture Decision Records
│   ├── versions.md           # Dependency versions
│   └── validation.md         # This guide
├── scripts/
│   ├── demo.sh               # Automated demo
│   └── cleanup.sh            # Safe cleanup
├── compose.yaml              # Docker Compose
├── pom.xml                   # Parent Maven POM
└── README.md
```

## License

MIT License - see [LICENSE](LICENSE)

---

*Built as part of the Architecture Portfolio Volume 2 POC series.*