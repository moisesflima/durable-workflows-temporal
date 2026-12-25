# ADR 002: Determinism and Side Effects in Workflows

## Status
Accepted

## Context
Temporal workflows must be **deterministic** - given the same input, they must produce the same sequence of commands (activity invocations, timer starts, signals sent). This is required for workflow replay, which is how Temporal recovers state after worker crashes.

Non-deterministic operations in workflow code will cause **non-deterministic errors** during replay, failing the workflow.

## Decision
We enforce strict separation between **workflow code** (deterministic orchestration) and **activity code** (side effects).

### Rules

1. **Never in Workflow Code**:
   - Direct database access (JPA, JDBC, repositories)
   - HTTP calls, gRPC, external service calls
   - `Thread.sleep()`, `System.currentTimeMillis()`, `new Date()`, `Instant.now()`
   - Random number generation (`Math.random()`, `UUID.randomUUID()`)
   - File I/O, logging frameworks with non-deterministic output
   - Spawning threads, using `ExecutorService`
   - Accessing Spring beans directly (use activities instead)

2. **Always in Activities**:
   - Database reads/writes
   - External API calls
   - Time-based operations (use `Workflow.currentTimeMillis()` in workflow)
   - Random generation
   - Any operation with side effects

3. **Workflow-Safe Operations**:
   - `Workflow.sleep(duration)` instead of `Thread.sleep()`
   - `Workflow.currentTimeMillis()` instead of `System.currentTimeMillis()`
   - `Workflow.newTimer(duration)` for durable timers
   - `Workflow.randomUUID()` for deterministic UUIDs
   - `Workflow.getLogger()` for workflow-safe logging
   - Local variable mutations, pure computations
   - `Workflow.await(condition)` for waiting on signals

## Implementation

### Workflow Implementation Pattern
```java
@Component
public class OnboardingWorkflowImpl implements OnboardingWorkflow {
    
    // Activity stub - side effects happen here
    private final OnboardingActivities activities = Workflow.newActivityStub(
        OnboardingActivities.class,
        ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(60))
            .setRetryOptions(RetryOptions.newBuilder()...)
            .build()
    );

    @Override
    public OnboardingResponse execute(OnboardingRequest request) {
        // ✓ Deterministic: local variable
        String workflowId = "onboarding-" + request.getExternalId();
        
        // ✓ Deterministic: activity call (command recorded)
        Onboarding onboarding = activities.initializeOnboarding(...);
        
        // ✓ Deterministic: workflow timer (command recorded)
        Workflow.sleep(Duration.ofHours(24));
        
        // ✓ Deterministic: signal handling
        Workflow.await(() -> approvalReceived);
        
        // ✗ WRONG - would cause non-determinism:
        // Thread.sleep(1000);
        // Instant.now();
        // onboardingRepository.save(...);
        // random.nextInt();
    }
}
```

### Activity Implementation Pattern
```java
@Component
public class OnboardingActivitiesImpl implements OnboardingActivities {
    
    @Autowired
    OnboardingRepository repository; // ✓ Spring beans OK in activities

    @Override
    @Transactional
    public Onboarding initializeOnboarding(Onboarding onboarding) {
        // ✓ Side effects allowed: DB write, time, random
        return repository.save(onboarding);
    }
}
```

## Testing Determinism

### Unit Test with TestWorkflowEnvironment
```java
@Test
void shouldExecuteDeterministically() {
    TestWorkflowEnvironment testEnv = TestWorkflowEnvironment.newInstance();
    Worker worker = testEnv.newWorker("test-queue");
    worker.registerWorkflowImplementationTypes(OnboardingWorkflowImpl.class);
    worker.registerActivitiesImplementations(new OnboardingActivitiesImpl());
    worker.start();

    WorkflowClient client = testEnv.getWorkflowClient();
    OnboardingWorkflow workflow = client.newWorkflowStub(...);
    
    // Execute - will record commands
    workflow.execute(request);
    
    // Replay happens automatically on worker restart
    // TestWorkflowEnvironment verifies determinism
}
```

### Time Skipping for Timer Testing
```java
@Test
void shouldSkipTimerForApprovalTimeout() {
    // Workflow has: Workflow.sleep(Duration.ofHours(24))
    // Test completes in milliseconds instead of 24 hours
    testEnv.sleep(Duration.ofHours(25)); // Virtual time advance
    
    // Workflow should have timed out
    assertThat(workflow.getState().getStatus()).isEqualTo(EXPIRED);
}
```

## Consequences

### Positive
- **Guaranteed correctness**: Replay works reliably after crashes
- **Testability**: Fast tests with virtual time
- **Debuggability**: Full workflow replay in Temporal UI
- **Maintainability**: Clear separation of concerns

### Negative
- **Learning curve**: Developers must unlearn traditional patterns
- **Code organization**: More classes (workflow + activities)
- **Spring integration**: Cannot inject Spring beans directly in workflows

### Mitigations
- Code reviews check for non-deterministic patterns
- Static analysis rules (custom Checkstyle/SpotBugs)
- Comprehensive test coverage with `TestWorkflowEnvironment`
- Documentation and team training

## Common Anti-Patterns to Avoid

| Anti-Pattern | Problem | Solution |
|--------------|---------|----------|
| `@Autowired Repository in workflow` | Non-deterministic DB access | Use activity |
| `Thread.sleep()` in workflow | Non-replayable | `Workflow.sleep()` |
| `Instant.now()` in workflow | Different on replay | `Workflow.currentTimeMillis()` |
| `UUID.randomUUID()` in workflow | Different on replay | `Workflow.randomUUID()` |
| `for (item : list) { activity.do(item) }` | Non-deterministic if list order changes | Sort list first |
| `if (random()) { activity.A } else { activity.B }` | Different branch on replay | Move decision to activity |

## References
- [Temporal Determinism](https://docs.temporal.io/docs/concepts/determinism)
- [Workflow Replay](https://docs.temporal.io/docs/concepts/workflow-replay)
- [Activity Best Practices](https://docs.temporal.io/docs/java/activities)