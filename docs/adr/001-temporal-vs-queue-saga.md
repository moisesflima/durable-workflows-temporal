# ADR 001: Temporal vs Queue-Based Saga

## Status
Accepted

## Context
We need to orchestrate a long-running B2B vendor onboarding process that involves:
- Document verification (potentially slow, external dependencies)
- Human approval (indefinite wait time)
- Resource provisioning (multiple steps, compensatable)
- Cancellation with compensation at any stage

Two main architectural approaches exist:

1. **Queue-Based Saga (Choreography/Orchestration)**: Using message queues (Kafka, RabbitMQ) with saga pattern
2. **Temporal (Durable Execution)**: Using Temporal's workflow engine for durable execution

## Decision
We choose **Temporal** for durable workflow orchestration.

## Rationale

### Durability & Reliability
- **Built-in persistence**: Workflow state automatically persisted, survives worker crashes/restarts
- **Exactly-once semantics**: Activities guaranteed to execute exactly once (with idempotency keys)
- **Automatic retries**: Configurable retry policies with exponential backoff
- **No message loss**: Unlike queues where messages can be lost or duplicated

### Human-in-the-Loop Support
- **Signals/Updates**: Native support for external signals (approval, rejection, cancellation)
- **Long waits**: Workflows can wait indefinitely for human input without resource consumption
- **Query API**: Real-time workflow state visibility without polling

### Developer Experience
- **Code-as-workflow**: Business logic in familiar Java, not DSL/YAML
- **Testing**: `TestWorkflowEnvironment` with virtual time skipping for timer testing
- **Debugging**: Full stack traces, workflow replay, Temporal Web UI
- **Versioning**: Built-in workflow versioning for schema evolution

### Operational Benefits
- **Visibility**: Temporal Web UI shows complete execution history
- **Replay**: Failed workflows can be replayed after bug fixes
- **Metrics**: Built-in observability (latency, throughput, errors)
- **Scalability**: Horizontal worker scaling without coordination

## Comparison

| Aspect | Queue-Based Saga | Temporal |
|--------|------------------|----------|
| State persistence | Manual (DB) | Automatic |
| Crash recovery | Manual replay | Automatic |
| Human signals | Custom implementation | Native (Signal/Update) |
| Long waits | Polling/TTL | Native (Workflow.sleep) |
| Retry logic | Manual/DLQ | Configurable policies |
| Testing | Integration only | Unit + time skipping |
| Debugging | Logs only | Full replay + UI |
| Versioning | Manual | Built-in |

## Consequences

### Positive
- **Zero infrastructure for state**: No separate saga state store needed
- **Exactly-once activities**: Critical for provisioning/compensation
- **Time skipping in tests**: Fast test execution for long-running workflows
- **Workflow versioning**: Safe deployment of workflow changes

### Negative
- **New dependency**: Temporal server cluster required
- **Learning curve**: Team needs to understand durable execution model
- **Operational complexity**: Temporal cluster management (though auto-setup helps for dev)
- **Vendor lock-in**: Temporal-specific APIs (mitigated by standard interfaces)

### Mitigations
- Use Temporal Spring Boot starter for integration
- Comprehensive test suite with `TestWorkflowEnvironment`
- Document operational procedures in runbook
- Keep business logic in activities (portable), workflow orchestration in Temporal

## Alternatives Considered

### Camunda/Zeebe
- BPMN-based, good for business analysts
- Rejected: More complex, less developer-friendly for code-first approach

### Custom State Machine + Queue
- Full control, no external dependency
- Rejected: Reinventing durability, retries, signals - high maintenance burden

### AWS Step Functions / Azure Logic Apps
- Cloud-managed workflow
- Rejected: Vendor lock-in, limited local development, cost at scale

## References
- [Temporal Documentation](https://docs.temporal.io/)
- [Temporal vs Queue-Based Saga](https://docs.temporal.io/blog/temporal-vs-queues)
- [Durable Execution Pattern](https://docs.temporal.io/docs/concepts/what-is-durable-execution)