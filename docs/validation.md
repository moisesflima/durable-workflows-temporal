# Validation Guide

## Prerequisites

- Java 21
- Maven 3.9+
- Docker & Docker Compose v2
- curl, jq (for demo script)
- 4GB+ RAM for containers

## Local Development

### Start All Services

```bash
docker-compose up -d
```

### Verify Services

```bash
# Check all containers healthy
docker-compose ps

# Onboarding API
curl http://localhost:8080/actuator/health

# Onboarding Worker
curl http://localhost:8081/actuator/health

# Temporal Server
curl http://localhost:7233/health  # gRPC health check
# Or check via Temporal Web UI
open http://localhost:8088
```

### Run Tests

```bash
# API tests
cd onboarding-api && ../mvnw verify

# Worker tests (includes workflow tests with time skipping)
cd onboarding-worker && ../mvnw verify
```

## Workflow Testing

### Start Onboarding Workflow

```bash
# Start new onboarding
curl -X POST http://localhost:8080/api/onboardings \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-test-001" \
  -d '{
    "externalId": "vendor-test-001",
    "companyName": "Test Vendor Inc",
    "contactEmail": "contact@testvendor.com",
    "contactName": "John Doe",
    "documents": [
      {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123"},
      {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "def456"}
    ]
  }'

# Response: 202 Accepted with onboardingId, temporalWorkflowId, temporalRunId
```

### Check Workflow State

```bash
# Get onboarding details with history
curl http://localhost:8080/api/onboardings/{onboardingId}

# List onboardings with pagination
curl "http://localhost:8080/api/onboardings?size=10"

# Filter by status
curl "http://localhost:8080/api/onboardings?status=AWAITING_APPROVAL"

# Get event history (audit trail)
curl http://localhost:8080/api/onboardings/{onboardingId}/events
```

### Approve Onboarding

```bash
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/approve \
  -H "Content-Type: application/json" \
  -d '{
    "actor": "admin@company.com",
    "reason": "All documents verified successfully"
  }'
```

### Reject Onboarding

```bash
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/reject \
  -H "Content-Type: application/json" \
  -d '{
    "actor": "admin@company.com",
    "reason": "Invalid business license - expired"
  }'
```

### Cancel Onboarding (with compensation)

```bash
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/cancel \
  -H "Content-Type: application/json" \
  -d '{
    "actor": "vendor@test.com",
    "reason": "Business decision to withdraw"
  }'
```

## Temporal Web UI

Open `http://localhost:8088` to access the Temporal Web UI:

1. **Workflows** - List all workflow executions
2. **Click workflow ID** - See execution timeline, history, stack traces
3. **Stack Trace** - View current workflow code position
4. **History** - Complete event history with timestamps
5. **Raw History** - JSON export for debugging

### Key UI Features

- **Search** by workflow ID, type, status
- **Filter** by time range, status
- **Replay** - Re-execute workflow for debugging
- **Stack Trace** - Shows exact line in workflow code

## Failure Lab

### Scenario 1: Document Verification Transient Failure

```bash
# The workflow automatically retries document checks 3 times
# Check activity attempts in database:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT id, document_type, status, check_attempts, last_check_error 
FROM documents WHERE onboarding_id = '<onboarding-id>';
"

# Expected: check_attempts increments on each retry
# After 3 attempts, either VALID or INVALID
```

### Scenario 2: Worker Crash During Workflow

```bash
# 1. Start workflow
# 2. Stop worker mid-execution
docker-compose stop onboarding-worker

# 3. Wait for Temporal to detect (heartbeat timeout ~30s)
# 4. Restart worker
docker-compose start onboarding-worker

# 5. Workflow automatically resumes from last checkpoint
# Verify in Temporal UI: workflow continues without data loss
```

### Scenario 3: Approval Timeout

```bash
# In production: workflow waits 24 hours for approval
# In tests: virtual time skipping demonstrates timeout

# Run test to see timeout behavior:
cd onboarding-worker && ../mvnw test -Dtest=OnboardingWorkflowTest#shouldHandleActivityRetriesWithVirtualTime

# Test uses testEnv.sleep(Duration.ofHours(25)) to skip 24h timer
```

### Scenario 4: Cancellation with Compensation

```bash
# 1. Start onboarding and approve (provisions resources)
# 2. Cancel before completion
curl -X POST http://localhost:8080/api/onboardings/{id}/cancel \
  -H "Content-Type: application/json" \
  -d '{"actor": "vendor@test.com", "reason": "Withdrew application"}'

# 3. Check compensation in database:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT resource_type, resource_id, status, compensated, compensation_error
FROM provisioned_resources WHERE onboarding_id = '<onboarding-id>';
"

# Expected: resources transition from ACTIVE -> COMPENSATING -> COMPENSATED
# 10% simulated failure rate for compensation
```

### Scenario 5: Duplicate Idempotency Key

```bash
# First request
curl -X POST http://localhost:8080/api/onboardings \
  -H "Idempotency-Key: idem-duplicate-test" \
  -H "Content-Type: application/json" \
  -d '{"externalId": "vendor-dup", "companyName": "Dup", "contactEmail": "dup@test.com", "documents": [{"documentType": "LICENSE", "fileName": "lic.pdf", "contentHash": "hash"}]}'

# Second request with SAME idempotency key
curl -X POST http://localhost:8080/api/onboardings \
  -H "Idempotency-Key: idem-duplicate-test" \
  -H "Content-Type: application/json" \
  -d '{"externalId": "vendor-dup", "companyName": "Dup", "contactEmail": "dup@test.com", "documents": [{"documentType": "LICENSE", "fileName": "lic.pdf", "contentHash": "hash"}]}'

# Expected: 409 Conflict, returns existing workflow
```

## Test Verification

### Run All Tests

```bash
# API tests (integration with Testcontainers)
cd onboarding-api && ../mvnw verify

# Worker tests (workflow + activity tests with TestWorkflowEnvironment)
cd onboarding-worker && ../mvnw verify

# Specific test classes
cd onboarding-worker && ../mvnw test -Dtest=OnboardingWorkflowTest
cd onboarding-worker && ../mvnw test -Dtest=OnboardingActivitiesTest
```

### Key Test Scenarios Covered

| Test | Verifies |
|------|----------|
| `OnboardingApiTest` | REST endpoints, idempotency, status transitions |
| `OnboardingWorkflowTest` | Workflow execution, signals, time skipping, retries |
| `OnboardingActivitiesTest` | Activity logic, retries, compensation, events |

### Test Reports

```bash
# View test reports
open onboarding-api/target/surefire-reports/index.html
open onboarding-worker/target/surefire-reports/index.html

# Coverage reports
open onboarding-api/target/site/jacoco/index.html
open onboarding-worker/target/site/jacoco/index.html
```

## Database Verification

### Connect to PostgreSQL

```bash
# Onboarding database
docker exec -it onboarding-postgres psql -U onboarding_user -d onboarding_db

# Temporal database
docker exec -it temporal-postgres psql -U temporal -d temporal
```

### Useful Queries

```sql
-- Onboarding status distribution
SELECT status, count(*) FROM onboardings GROUP BY status;

-- Documents with attempt counts
SELECT document_type, status, check_attempts, last_check_error 
FROM documents ORDER BY created_at DESC LIMIT 20;

-- Event audit trail
SELECT event_type, actor, reason, created_at 
FROM onboarding_events WHERE onboarding_id = '<id>' ORDER BY created_at;

-- Provisioned resources
SELECT resource_type, resource_id, status, compensated, compensation_error
FROM provisioned_resources WHERE onboarding_id = '<id>';

-- Temporal workflow executions
SELECT workflow_id, run_id, workflow_type, status, start_time, close_time
FROM executions WHERE workflow_type = 'OnboardingWorkflow';
```

## Troubleshooting

### Port Conflicts
```bash
# Check what's using ports
lsof -i :8080 -i :8081 -i :7233 -i :8088 -i :5432 -i :5433
```

### Temporal Connection Issues
```bash
# Check Temporal logs
docker-compose logs temporal

# Check worker logs
docker-compose logs onboarding-worker

# Verify Temporal UI accessible
curl http://localhost:8088/api/workflows
```

### Database Connection Issues
```bash
# Check PostgreSQL logs
docker-compose logs postgres
docker-compose logs temporal-postgres

# Connect directly
docker exec -it onboarding-postgres psql -U onboarding_user -d onboarding_db
```

### Worker Not Polling
```bash
# Check worker registration
docker-compose logs onboarding-worker | grep -i "task queue\|worker\|poll"

# Verify task queue name matches
# Both API and Worker must use same task queue: "onboarding-task-queue"
```

## Cleanup

```bash
chmod +x scripts/cleanup.sh
./scripts/cleanup.sh
```

## Expected Test Results

### API Tests
- 6+ integration tests (CRUD, idempotency, status filtering)

### Worker Tests
- 4+ workflow tests (happy path, rejection, cancellation, time skipping, retries)
- 6+ activity tests (initialize, create documents, provision, compensate, complete, fail)
- All using TestWorkflowEnvironment with virtual time

### Coverage Targets
- Workflow code: 90%+ (deterministic paths)
- Activity code: 80%+ (side effects)
- Overall: 75%+

## CI Pipeline

```yaml
# .github/workflows/ci.yml
- Build & Test (API + Worker)
- Static Analysis (SpotBugs, Checkstyle)
- Workflow Tests with TestWorkflowEnvironment
- Activity Tests with Testcontainers
- Docker Build Verification
- Dependency Check (OWASP)
```

## Demo Script

```bash
chmod +x scripts/demo.sh
./scripts/demo.sh
```

The demo script demonstrates:
1. Starting services
2. Creating onboarding workflow
3. Checking state (AWAITING_APPROVAL)
4. Approving -> provisioning -> completion
5. Rejection scenario
6. Cancellation with compensation
7. Idempotency verification
8. Temporal UI visualization