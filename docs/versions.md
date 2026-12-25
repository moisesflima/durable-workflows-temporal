# Dependency Versions

> Recorded on: 2024-12-23
> Source: Maven Central, Spring.io, Temporal.io, Official project documentation

## Core Framework

| Dependency | Version | Source | Notes |
|------------|---------|--------|-------|
| Java | 21 LTS | Eclipse Temurin | JDK 21.0.2 |
| Maven | 3.9.6 | Apache Maven | Wrapper included |
| Spring Boot | 3.2.5 | Spring.io | Stable, compatible with Temporal Spring Boot 1.2.x |
| Temporal SDK | 1.23.0 | Temporal.io | Core SDK |
| Temporal Spring Boot | 1.2.0 | Temporal.io | Spring Boot integration |
| Spring Doc (OpenAPI) | 2.3.0 | Springdoc.org | Spring Boot 3 compatible |

## Database

| Dependency | Version | Source | Notes |
|------------|---------|--------|-------|
| PostgreSQL Driver | 42.7.3 | JDBC | PostgreSQL 16 compatible |
| Flyway | 10.15.0 | FlywayDB | Database migrations |
| Hibernate | 6.4.4.Final | Spring Boot BOM | Via Spring Boot 3.2.5 |

## Testing

| Dependency | Version | Source | Notes |
|------------|---------|--------|-------|
| JUnit Jupiter | 5.10.2 | JUnit.org | Via Spring Boot BOM |
| Testcontainers | 1.19.7 | Testcontainers.org | PostgreSQL module |
| Temporal Testing | 1.23.0 | Temporal.io | `TestWorkflowEnvironment` |
| AssertJ | 3.25.3 | AssertJ | Fluent assertions |
| Mockito | 5.11.0 | Mockito | Mocking framework |

## Build Plugins

| Plugin | Version | Source | Notes |
|--------|---------|--------|-------|
| Maven Compiler | 3.13.0 | Apache | Java 21 |
| Spring Boot Maven | 3.2.5 | Spring.io | Repackage |
| SpotBugs Maven | 4.8.6.0 | SpotBugs | Static analysis |
| Checkstyle Maven | 3.3.1 | Checkstyle | Code style |
| JaCoCo Maven | 0.8.11 | JaCoCo | Coverage |
| Failsafe | 3.2.5 | Apache | Integration tests |

## Infrastructure

| Component | Version | Source | Notes |
|-----------|---------|--------|-------|
| PostgreSQL | 16-alpine | Docker Hub | Both onboarding & temporal DBs |
| Temporal Server | 1.23.0 | Temporal.io | Auto-setup image |
| Temporal UI | 2.28.0 | Temporal.io | Web UI |
| Temporal CLI | 1.23.0 | Temporal.io | For admin operations |

## Compatibility Matrix

```
Java 21
  └── Spring Boot 3.2.x
        ├── Temporal SDK 1.23.x ✓
        ├── Temporal Spring Boot 1.2.x ✓
        ├── Spring Data JPA 3.2.x ✓
        ├── Spring Web 3.2.x ✓
        ├── Spring Test 3.2.x ✓
        └── Spring Actuator 3.2.x ✓

Temporal SDK 1.23.x
  └── Spring Boot 3.2.x ✓
  └── Temporal Testing 1.23.x ✓ (TestWorkflowEnvironment)
  └── Testcontainers 1.19.x ✓

TestWorkflowEnvironment
  └── JUnit 5.10.x ✓
  └── Virtual time skipping ✓
  └── Workflow replay verification ✓
```

## Version Selection Rationale

### Spring Boot 3.2.5 (not 3.3.x)
- Temporal Spring Boot 1.2.x requires Spring Boot 3.2.x
- 3.3.x support would need Temporal Spring Boot 1.3.x (not stable at recording)
- 3.2.5 is latest stable in 3.2 line with security patches

### Temporal SDK 1.23.0
- Latest stable with Spring Boot 3.2.x compatibility
- Includes `TestWorkflowEnvironment` for testing
- Supports Signals, Updates, Queries, Versioning
- Go-based server (auto-setup image includes PostgreSQL)

### Temporal Spring Boot 1.2.0
- Official Spring Boot integration
- Auto-configures WorkflowClient, Worker, Activity/Workflow registration
- Supports `@WorkflowImpl` annotation

### PostgreSQL 16
- Current LTS version (supported until Nov 2028)
- Compatible with Testcontainers PostgreSQL module
- JSONB, UUID, and modern indexing features

### Testcontainers 1.19.7
- Latest stable with good Spring Boot 3 integration
- PostgreSQL module tested with PostgreSQL 16
- Ryuk container for cleanup works reliably

### Temporal Testing 1.23.0
- Provides `TestWorkflowEnvironment` with virtual time
- Enables workflow replay verification
- Supports time skipping for timer testing
- Integrates with JUnit 5

## Update Policy

| Category | Frequency | Process |
|----------|-----------|---------|
| Security patches (CVEs) | Immediate | Dependabot PRs, manual verification |
| Minor versions (patch) | Monthly | Dependabot grouped PRs, CI validation |
| Major versions | Quarterly | Manual evaluation, compatibility testing |
| Spring Boot minor | Per release line | Test with Temporal compatibility matrix |
| Temporal minor | Per release | Test with TestWorkflowEnvironment |

## Known Constraints

1. **Temporal Spring Boot + Spring Boot**: Must match compatibility matrix
   - Temporal Spring Boot 1.2.x → Spring Boot 3.2.x only
   - Temporal Spring Boot 1.3.x → Spring Boot 3.3.x (when stable)

2. **TestWorkflowEnvironment + JUnit**: Requires JUnit 5.10+
   - Virtual time skipping needs recent JUnit

3. **JaCoCo + Java 21**: Version 0.8.11+ required
   - Older versions don't support class file format 65

4. **SpotBugs + Java 21**: Version 4.8.0+ required
   - Analyzes bytecode for bug patterns

5. **Temporal Server + PostgreSQL**: Auto-setup uses embedded PostgreSQL
   - Production needs external PostgreSQL

## Verification Commands

```bash
# Check Java version
java -version
# openjdk version "21.0.2" 2024-01-16 LTS

# Check Maven version
./mvnw -version
# Apache Maven 3.9.6

# Check Spring Boot version in project
./mvnw help:evaluate -Dexpression=spring-boot.version -q -DforceStdout

# Check Temporal SDK version
./mvnw help:evaluate -Dexpression=temporal.version -q -DforceStdout

# Check Temporal Spring Boot version
./mvnw help:evaluate -Dexpression=temporal-spring-boot.version -q -DforceStdout

# Verify all dependencies resolve
./mvnw dependency:resolve -q

# Check for vulnerability (OWASP)
./mvnw org.owasp:dependency-check-maven:check

# Run workflow tests with time skipping
cd onboarding-worker && ../mvnw test -Dtest=OnboardingWorkflowTest

# Run activity tests
cd onboarding-worker && ../mvnw test -Dtest=OnboardingActivitiesTest
```