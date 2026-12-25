# Durable Workflows with Temporal (PT-BR)

> **Onboarding de clientes retomável com timers duráveis, sinais de aprovação, retries, cancelamento e atividades de compensação.**

## Problema

Processos de negócio de longa duração como onboarding de fornecedores B2B requerem:
- **Durabilidade**: Processo deve sobreviver a crashes de workers, deployments, falhas de infraestrutura
- **Human-in-the-loop**: Etapas de aprovação que podem levar dias
- **Confiabilidade**: Falhas transitórias (rede, APIs externas) não devem perder progresso
- **Compensação**: Cancelamentos devem limpar recursos provisionados
- **Observabilidade**: Trilha de auditoria completa de cada decisão e ação

Sagas baseadas em filas tradicionais requerem gerenciamento manual de estado, lógica de retry customizada e tratamento complexo de compensação. Este POC demonstra como o modelo de **execução durável do Temporal** resolve esses desafios com simplicidade de código-como-workflow.

## Arquitetura em Resumo

```
┌─────────────────────────────────────────────────────────────────┐
│                    Onboarding API (Spring Boot)                 │
│  Endpoints REST: iniciar workflow, consultar estado, aprovar/rejeitar │
└────────────────────────────┬────────────────────────────────────┘
                             │ gRPC (WorkflowClient)
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│                    Temporal Server (Go + PostgreSQL)            │
│  Execução de workflow, persistência, timers, sinais, Web UI    │
└────────────────────────────┬────────────────────────────────────┘
                             │ gRPC (Worker)
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│              Onboarding Worker (Spring Boot)                    │
│  • OnboardingWorkflowImpl - orquestração determinística        │
│  • OnboardingActivitiesImpl - efeitos colaterais (DB, APIs)    │
└────────────────────────────┬────────────────────────────────────┘
                             │ JDBC
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│              PostgreSQL (Domínio + Audit Trail)                 │
│  onboardings, documents, provisioned_resources, onboarding_events│
└─────────────────────────────────────────────────────────────────┘
```

## Fluxo do Workflow

```mermaid
flowchart TD
    A[Iniciar Onboarding] --> B[Inicializar Registro]
    B --> C[Criar Documentos]
    C --> D[Verificar Documentos<br/>com Retries]
    D --> E{Todos Válidos?}
    E -->|Não| F[Falhar Workflow]
    E -->|Sim| G[Aguardar Aprovação Humana<br/>(Sinal, timeout 24h)]
    G --> H{Aprovado?}
    H -->|Rejeitado| I[Falhar Workflow]
    H -->|Cancelado| J[Compensar Recursos]
    H -->|Aprovado| K[Provisionar Recursos]
    K --> L[Completar Onboarding]
    J --> M[Cancelar Workflow]
    F --> N[Status: FAILED]
    I --> N
    M --> O[Status: CANCELLED]
    L --> P[Status: ACTIVE]
```

## Capacidades Demonstradas

- ✅ **Timers Duráveis**: Timeout de aprovação de 24h (testado com virtual time skipping)
- ✅ **Signals/Updates**: Aprovação, rejeição, cancelamento humano via REST
- ✅ **Retries de Atividades**: Backoff exponencial para falhas transitórias de verificação
- ✅ **Idempotência**: Header `Idempotency-Key` previne workflows duplicados
- ✅ **Compensação**: Cancelamento aciona desprovisionamento de recursos com retry
- ✅ **Audit Trail**: Histórico completo de eventos na tabela `onboarding_events`
- ✅ **Testes**: `TestWorkflowEnvironment` com tempo virtual para testes rápidos
- ✅ **Observabilidade**: Temporal Web UI para visualização de workflows

## Trade-offs e ADRs

| ADR | Decisão | Racional |
|-----|---------|----------|
| [001](docs/adr/001-temporal-vs-queue-saga.md) | Temporal sobre Saga baseada em filas | Durabilidade built-in, sinais, retries, testes |
| [002](docs/adr/002-determinism-and-side-effects.md) | Separação estrita workflow/activity | Replay determinístico, side effects seguros |
| [003](docs/adr/003-workflow-versioning.md) | Versionamento Temporal com `getVersion()` | Deployments seguros, continuidade in-flight |

## Início Rápido

### Pré-requisitos

- Java 21
- Maven 3.9+
- Docker & Docker Compose v2
- 4GB+ RAM para containers

### Iniciar a Demo

```bash
# Clone e entre
git clone <este-repo>
cd durable-workflows-temporal

# Inicie todos os serviços (PostgreSQL, Temporal, API, Worker)
docker-compose up -d

# Aguarde health checks (30-60s)
docker-compose ps

# Execute demo automatizada
chmod +x scripts/demo.sh
./scripts/demo.sh
```

### Teste Manual

```bash
# Iniciar workflow de onboarding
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

# Verificar status (deve ser AWAITING_APPROVAL)
curl http://localhost:8080/api/onboardings/{onboardingId}

# Aprovar
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/approve \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "Todos documentos verificados"}'

# Ou rejeitar
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/reject \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "Licença inválida"}'

# Ou cancelar (aciona compensação)
curl -X POST http://localhost:8080/api/onboardings/{onboardingId}/cancel \
  -H "Content-Type: application/json" \
  -d '{"actor": "vendor@acme.com", "reason": "Retiraram aplicação"}'
```

### Temporal Web UI

Abra `http://localhost:8088` para visualizar execução de workflows:
- Buscar por workflow ID
- Ver timeline de execução
- Inspecionar stack traces
- Ver retries e durações de atividades

## Laboratório de Falhas

### Cenário 1: Falha Transitória na Verificação de Documentos

```bash
# Atividade configurada para falhar nas primeiras 2 tentativas (70% chance)
# Verificar tentativas no banco:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT document_type, status, check_attempts, last_check_error 
FROM documents WHERE onboarding_id = '<id>';
"
# Esperado: check_attempts = 3, status = VALID (após retries)
```

### Cenário 2: Recuperação de Crash do Worker

```bash
# 1. Iniciar workflow
# 2. Derrubar worker no meio da execução
docker-compose stop onboarding-worker

# 3. Aguardar 30s para detecção pelo Temporal
# 4. Reiniciar worker
docker-compose start onboarding-worker

# 5. Workflow retoma automaticamente - zero perda de dados
# Verificar no Temporal UI: execução continuada
```

### Cenário 3: Timeout de Aprovação (Tempo Virtual)

```bash
# Em testes: testEnv.sleep(Duration.ofHours(25)) pula timer de 24h
cd onboarding-worker && ../mvnw test -Dtest=OnboardingWorkflowTest#shouldHandleActivityRetriesWithVirtualTime

# Em produção: workflow transiciona para FAILED após 24h
```

### Cenário 4: Cancelamento com Compensação

```bash
# Cancelar após recursos provisionados
curl -X POST http://localhost:8080/api/onboardings/{id}/cancel \
  -H "Content-Type: application/json" \
  -d '{"actor": "vendor@test.com", "reason": "Retiraram"}'

# Verificar compensação:
docker exec onboarding-postgres psql -U onboarding_user -d onboarding_db -c "
SELECT resource_type, status, compensated FROM provisioned_resources WHERE onboarding_id = '<id>';
"
# Esperado: ACTIVE -> COMPENSATING -> COMPENSATED
```

## Testes e Qualidade

| Camada | Ferramenta | Cobertura |
|--------|------------|-----------|
| Unit | JUnit 5, Mockito | Lógica de atividades |
| Workflow | `TestWorkflowEnvironment` | Time skipping, sinais, retries |
| Integração | Testcontainers (PostgreSQL) | Operações DB de atividades |
| Análise Estática | SpotBugs, Checkstyle | Qualidade de código |
| Segurança | OWASP Dependency Check | Vulnerabilidades |

### Pipeline CI

```yaml
# .github/workflows/ci.yml
- Build & Test (API + Worker)
- Workflow Tests com virtual time skipping
- Activity Tests com Testcontainers
- Análise Estática
- Verificação Docker Build
- Dependency Check
```

## API e Contratos

### OpenAPI Specs

- API: `http://localhost:8080/swagger-ui.html`
- Worker: `http://localhost:8081/swagger-ui.html` (apenas actuator)

### Endpoints Principais

```bash
# Gerenciamento de Workflow
POST   /api/onboardings                    # Iniciar workflow (202 Accepted)
GET    /api/onboardings/{id}               # Detalhes + histórico
GET    /api/onboardings                    # Listar com paginação/filtro
GET    /api/onboardings/{id}/events        # Audit trail

# Sinais Humanos
POST   /api/onboardings/{id}/approve       # Aprovar workflow
POST   /api/onboardings/{id}/reject        # Rejeitar workflow
POST   /api/onboardings/{id}/cancel        # Cancelar + compensar

# Idempotência
Header: Idempotency-Key: <chave-única>      # Previne duplicatas
```

### Exemplos de Requisições

```bash
# Iniciar onboarding
curl -X POST http://localhost:8080/api/onboardings \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-unico-123" \
  -d '{
    "externalId": "vendor-123",
    "companyName": "Acme Corp",
    "contactEmail": "contact@acme.com",
    "documents": [
      {"documentType": "BUSINESS_LICENSE", "fileName": "license.pdf", "contentHash": "sha256..."},
      {"documentType": "TAX_CERTIFICATE", "fileName": "tax.pdf", "contentHash": "sha256..."}
    ]
  }'

# Aprovar
curl -X POST http://localhost:8080/api/onboardings/{id}/approve \
  -H "Content-Type: application/json" \
  -d '{"actor": "admin@company.com", "reason": "Verificado"}'
```

## Limitações Conhecidas e Próximos Passos

### Limitações Atuais

1. **Atividades Simuladas**: Verificação de documento, provisionamento são simulados (sucesso/falha aleatória)
2. **Sem Auth Real**: API usa identificação de actor baseada em header
3. **Single Task Queue**: Sem separação de prioridade para diferentes tipos de atividade
4. **Sem Export de Métricas**: Métricas Prometheus não configuradas na demo
5. **Temporal Auto-Setup**: Deployment Temporal apenas para desenvolvimento

### Melhorias Futuras

- [ ] Verificação real de documentos (OCR, APIs externas)
- [ ] Autenticação OAuth2/OIDC
- [ ] Dashboards Prometheus/Grafana
- [ ] Deployment Temporal multi-região
- [ ] Workflow update API para migrações in-flight
- [ ] Task queues de prioridade para diferenciação de SLA
- [ ] Integrações de provisionamento reais (AWS, Kubernetes, etc.)

## Estrutura do Projeto

```
durable-workflows-temporal/
├── onboarding-api/           # REST API + Workflow Client
│   ├── src/main/java/...
│   │   ├── api/              # Controllers, DTOs
│   │   ├── domain/           # Entidades JPA
│   │   ├── workflow/         # Interface do workflow
│   │   ├── activity/         # Interface da activity
│   │   └── repository/       # Repositories JPA
│   ├── src/test/...          # Testes de integração da API
│   └── Dockerfile
├── onboarding-worker/        # Temporal Worker
│   ├── src/main/java/...
│   │   ├── worker/           # Implementação do workflow
│   │   └── activity/         # Implementações das activities
│   ├── src/test/...          # Testes de workflow + activity
│   └── Dockerfile
├── docs/
│   ├── architecture.md       # Diagramas C4 + sequence
│   ├── adr/                  # Architecture Decision Records
│   ├── versions.md           # Versões de dependências
│   └── validation.md         # Este guia
├── scripts/
│   ├── demo.sh               # Demo automatizada
│   └── cleanup.sh            # Cleanup seguro
├── compose.yaml              # Docker Compose
├── pom.xml                   # Parent Maven POM
└── README.md
```

## Licença

Licença MIT - veja [LICENSE](LICENSE)

---

*Construído como parte da série POCs do Portfólio de Arquitetura Volume 2.*