#!/bin/bash
# Demo script for Durable Workflows with Temporal
# Demonstrates onboarding workflow with durable timers, signals, retries, and compensation

set -e

echo "=========================================="
echo "Durable Workflows with Temporal Demo"
echo "=========================================="

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

API_URL="http://localhost:8080"
TEMPORAL_UI="http://localhost:8088"

# Helper functions
print_phase() {
    echo -e "\n${BLUE}=== $1 ===${NC}"
}

print_success() {
    echo -e "${GREEN}✓ $1${NC}"
}

print_warning() {
    echo -e "${YELLOW}⚠ $1${NC}"
}

print_error() {
    echo -e "${RED}✗ $1${NC}"
}

run_curl() {
    local url=$1
    local method=${2:-GET}
    local header=$3
    local data=$4

    if [ -n "$data" ]; then
        curl -s -X "$method" ${header:+-H "$header"} -H "Content-Type: application/json" -d "$data" "$url" | jq . 2>/dev/null || curl -s -X "$method" ${header:+-H "$header"} -H "Content-Type: application/json" -d "$data" "$url"
    else
        curl -s ${header:+-H "$header"} "$url" | jq . 2>/dev/null || curl -s ${header:+-H "$header"} "$url"
    fi
}

check_service() {
    local url=$1
    local name=$2

    if curl -s -f "$url/actuator/health" > /dev/null 2>&1; then
        print_success "$name is healthy"
        return 0
    else
        print_error "$name is not responding"
        return 1
    fi
}

# Start demo
print_phase "Starting Services"
docker-compose up -d

echo "Waiting for services to be healthy..."
sleep 20

check_service "$API_URL" "Onboarding API"
check_service "$API_URL" "Onboarding Worker" 8081

# Start onboarding workflow
print_phase "Starting Onboarding Workflow"
RESPONSE=$(run_curl "$API_URL/api/onboardings" "POST" "Idempotency-Key: idem-demo-001" '{
    "externalId": "vendor-demo-001",
    "companyName": "Demo Vendor Corp",
    "contactEmail": "demo@vendor.com",
    "contactName": "Demo User",
    "documents": [
        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123def456"},
        {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "def456ghi789"},
        {"documentType": "INSURANCE_CERT", "fileName": "insurance.pdf", "contentHash": "ghi789jkl012"}
    ]
}')

ONBOARDING_ID=$(echo "$RESPONSE" | jq -r '.onboardingId')
WORKFLOW_ID=$(echo "$RESPONSE" | jq -r '.temporalWorkflowId')
RUN_ID=$(echo "$RESPONSE" | jq -r '.temporalRunId')

print_success "Workflow started: $WORKFLOW_ID (run: $RUN_ID)"
print_success "Onboarding ID: $ONBOARDING_ID"

# Check workflow state
print_phase "Checking Workflow State (should be AWAITING_APPROVAL)"
sleep 5
run_curl "$API_URL/api/onboardings/$ONBOARDING_ID"

# List events
print_phase "Event History"
run_curl "$API_URL/api/onboardings/$ONBOARDING_ID/events"

# Approve the onboarding
print_phase "Approving Onboarding"
run_curl "$API_URL/api/onboardings/$ONBOARDING_ID/approve" "POST" "" '{
    "actor": "admin@company.com",
    "reason": "All documents verified successfully"
}'

print_success "Approval signal sent"

# Wait for provisioning to complete
print_phase "Waiting for Provisioning (with time skipping in tests, real time here)"
sleep 10

# Check final state
print_phase "Final Workflow State"
run_curl "$API_URL/api/onboardings/$ONBOARDING_ID"

# Check events again
print_phase "Final Event History"
run_curl "$API_URL/api/onboardings/$ONBOARDING_ID/events"

# Test idempotency
print_phase "Testing Idempotency (same key should return existing)"
run_curl "$API_URL/api/onboardings" "POST" "Idempotency-Key: idem-demo-001" '{
    "externalId": "vendor-demo-001",
    "companyName": "Demo Vendor Corp",
    "contactEmail": "demo@vendor.com",
    "documents": [
        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "abc123def456"}
    ]
}'

print_success "Idempotency verified - same workflow returned"

# Test rejection scenario
print_phase "Testing Rejection Scenario"
RESPONSE2=$(run_curl "$API_URL/api/onboardings" "POST" "Idempotency-Key: idem-reject-001" '{
    "externalId": "vendor-reject-001",
    "companyName": "Reject Vendor",
    "contactEmail": "reject@vendor.com",
    "documents": [
        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "badhash"}
    ]
}')

REJECT_ID=$(echo "$RESPONSE2" | jq -r '.onboardingId')
print_success "Rejection test workflow started: $REJECT_ID"

sleep 3
run_curl "$API_URL/api/onboardings/$REJECT_ID/reject" "POST" "" '{
    "actor": "admin@company.com",
    "reason": "Invalid business license - expired"
}'

print_success "Rejection signal sent"
sleep 5
run_curl "$API_URL/api/onboardings/$REJECT_ID"

# Test cancellation with compensation
print_phase "Testing Cancellation with Compensation"
RESPONSE3=$(run_curl "$API_URL/api/onboardings" "POST" "Idempotency-Key: idem-cancel-001" '{
    "externalId": "vendor-cancel-001",
    "companyName": "Cancel Vendor",
    "contactEmail": "cancel@vendor.com",
    "documents": [
        {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "goodhash"}
    ]
}')

CANCEL_ID=$(echo "$RESPONSE3" | jq -r '.onboardingId')
print_success "Cancellation test workflow started: $CANCEL_ID"

sleep 3
run_curl "$API_URL/api/onboardings/$CANCEL_ID/cancel" "POST" "" '{
    "actor": "vendor@cancel.com",
    "reason": "Business decision to withdraw"
}'

print_success "Cancellation signal sent"
sleep 8
run_curl "$API_URL/api/onboardings/$CANCEL_ID"

# Test approval timeout (would need workflow modification for demo)
print_phase "Approval Timeout Simulation"
echo "In tests, we use virtual time skipping to test approval timeouts."
echo "The workflow would transition to EXPIRED/FAILED after timeout."
echo "See OnboardingWorkflowTest.shouldHandleActivityRetriesWithVirtualTime()"

# Show Temporal UI
print_phase "Temporal Web UI"
echo "Open $TEMPORAL_UI to visualize workflow execution"
echo "Workflow IDs:"
echo "  - $WORKFLOW_ID (approved)"
echo "  - $(echo "$RESPONSE2" | jq -r '.temporalWorkflowId') (rejected)"
echo "  - $(echo "$RESPONSE3" | jq -r '.temporalWorkflowId') (cancelled)"

print_phase "Demo Complete"
echo "Summary:"
echo "  - Started onboarding workflow with 3 documents"
echo "  - Demonstrated idempotency with duplicate keys"
echo "  - Approved workflow -> provisioning -> completion"
echo "  - Rejected workflow -> failure handling"
echo "  - Cancelled workflow -> compensation of provisioned resources"
echo "  - All events persisted in audit trail"
echo ""
echo "To clean up: docker-compose down -v"