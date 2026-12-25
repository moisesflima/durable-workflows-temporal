# ADR 003: Workflow Versioning Strategy

## Status
Accepted

## Context
Workflows are long-running and can span weeks or months. When we deploy new code, existing workflow executions continue running the old version. We need a strategy to:
1. Safely deploy workflow changes without breaking in-flight executions
2. Migrate in-flight workflows to new versions when needed
3. Maintain backward compatibility

## Decision
We adopt **Temporal's built-in workflow versioning** using `Workflow.getVersion()` and follow these principles:

### Versioning Principles

1. **Never change workflow logic in a way that breaks replay** for existing executions
2. **Use `Workflow.getVersion(changeId, minSupported, maxSupported)`** for any logic change
3. **Default to new version** for new workflow executions
4. **Patch in-flight workflows** only when necessary (via `Workflow.patch()` or versioning)

### Change Categories

| Change Type | Versioning Required? | Example |
|-------------|---------------------|---------|
| New activity added | Yes | Adding new provisioning step |
| Activity signature changed | Yes | Adding parameter to activity |
| Branching logic changed | Yes | Changing approval flow |
| Retry policy changed | No (activity option) | Increasing max attempts |
| New signal/query added | No | Adding cancellation signal |
| Bug fix in activity | No | Fixing activity logic |

### Implementation Pattern

```java
@Override
public OnboardingResponse execute(OnboardingRequest request) {
    // Version 1: Original flow
    Onboarding onboarding = activities.initializeOnboarding(...);
    
    // Version 2: Added document verification step
    if (Workflow.getVersion("document-verification-step", 
                           Workflow.DEFAULT_VERSION, 2) >= 2) {
        List<Document> docs = activities.createDocuments(...);
        activities.verifyDocuments(docs);
    }
    
    // Version 3: Changed approval to require two approvers
    if (Workflow.getVersion("dual-approval", 
                           Workflow.DEFAULT_VERSION, 3) >= 3) {
        awaitDualApproval();
    } else {
        awaitSingleApproval();
    }
    
    // Always use latest for new executions
    List<ProvisionedResource> resources = activities.provisionResources(...);
    return OnboardingResponse.from(...);
}
```

### Version Constants
```java
public class WorkflowVersions {
    public static final String DOCUMENT_VERIFICATION = "document-verification-step";
    public static final String DUAL_APPROVAL = "dual-approval";
    public static final String ENHANCED_COMPENSATION = "enhanced-compensation";
    
    // Current version for new workflows
    public static final int CURRENT = 3;
}
```

## Deployment Strategy

### 1. Backward-Compatible Changes (Default)
- Add new version checks with `maxSupported = CURRENT`
- New workflows use new logic, old workflows continue with old logic
- No migration needed

### 2. Breaking Changes (Requires Migration)
- Use `Workflow.patch()` for in-flight migration (rare)
- Or allow old workflows to complete, new ones use new version
- Document migration procedure in runbook

### 3. Activity Changes
- Activities are versioned by name (activity type)
- Deploy new activity workers alongside old ones
- Use different task queues for gradual rollout

## Versioning Rules

### DO
```java
// ✓ Add new version check for new logic
if (Workflow.getVersion("new-feature", DEFAULT_VERSION, 2) >= 2) {
    newLogic();
} else {
    oldLogic();
}

// ✓ Use constants for change IDs
Workflow.getVersion(WorkflowVersions.DUAL_APPROVAL, DEFAULT_VERSION, 3)
```

### DON'T
```java
// ✗ Remove version check - breaks replay for old executions
// if (condition) { newLogic(); } else { oldLogic(); }

// ✗ Change changeId string - treated as new change
Workflow.getVersion("dual-approval-v2", ...) // Different from "dual-approval"

// ✗ Use dynamic values in version check
Workflow.getVersion("feature-" + someVariable, ...) // Non-deterministic!
```

## Testing Versioned Workflows

```java
@Test
void shouldExecuteV1LogicForExistingWorkflows() {
    // Simulate workflow started with version 1
    TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    env.registerWorkflowImplementationTypes(OnboardingWorkflowImpl.class);
    
    // Execute with version 1 behavior
    // Verify old logic path taken
}

@Test
void shouldExecuteV2LogicForNewWorkflows() {
    // New workflow executions should use version 2+
    // Verify new logic path taken
}

@Test
void shouldReplayCorrectlyAfterWorkerRestart() {
    // Start workflow, kill worker, restart
    // Verify same execution continues correctly
}
```

## Local Development

### Running Multiple Versions
```yaml
# docker-compose.override.yml for local testing
services:
  temporal:
    environment:
      - TEMPORAL_CLI_ADDRESS=temporal:7233
```

### Workflow Update (Temporal 1.21+)
For in-flight migration without versioning:
```java
// In workflow
Workflow.updateHandle("migrate-to-v2", this::migrateToV2);

// Client side
client.newWorkflowStub(OnboardingWorkflow.class, workflowId)
      .update("migrate-to-v2", MigrationInput.builder().build());
```

## Consequences

### Positive
- **Zero-downtime deployments**: Old workflows complete, new ones use new logic
- **Safe rollbacks**: Version checks allow instant rollback
- **Audit trail**: Change IDs document evolution
- **Testable**: Each version path testable independently

### Negative
- **Code complexity**: Version checks add branches
- **Technical debt**: Old version paths accumulate
- **Debugging**: Multiple logic paths in single workflow

### Mitigations
- Limit active versions to 3-4 maximum
- Clean up old version paths after all in-flight workflows complete
- Document version history in CHANGELOG
- Use feature flags for gradual rollout

## References
- [Temporal Workflow Versioning](https://docs.temporal.io/docs/java/workflow-versioning)
- [Workflow Patching](https://docs.temporal.io/docs/java/patching)
- [Workflow Updates](https://docs.temporal.io/docs/java/updates)