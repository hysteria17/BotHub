# BotHub: Instructions for Coding Agents

## Project context

BotHub is a local, test-only application for teaching application security. Never deploy it to production. Use only synthetic data throughout the application.

Users browse, create, and chat with meta-prompt bots. They select an available LLM model and spend Botties on successful model requests. The stack is React/TypeScript, Java/Spring Boot/Hibernate, PostgreSQL, and Redis.

## Language

- Write all project files, specifications, documentation, code comments, user-facing text, and agent instructions in English.
- Keep external tool output or third-party content in its original language only when quoting or preserving it is necessary; explain its relevance in English.

## Before you change anything

- Read the [README](README.md) for local setup. Read the relevant specifications for the task:
  - [Product specification](docs/product-specification.md) for behavior, permissions, and documented educational scenarios.
  - [Architecture](docs/architecture.md) for stack, project structure, and local services.
  - [Entity domain model](docs/entity-domain-model.md) for persistence, relationships, and schema constraints.
  - [API conventions](docs/api-conventions.md) for HTTP endpoints and their clients. Follow the shared defaults and document necessary deviations in the affected endpoint contract.
- Resolve missing details without asking for clarification. Make conventional choices within the approved scope, state assumptions briefly, and record unresolved decisions separately from approved requirements.

## Local commands

| Task | Command from the repository root |
| --- | --- |
| Check resolved Compose services | `podman compose config --services` |
| Start PostgreSQL and Redis | `podman compose up -d` |
| Check service status | `podman compose ps` |

Use `podman compose` as the preferred way to manage local PostgreSQL and Redis. Follow the [README](README.md#local-infrastructure) for the Podman machine, Compose provider, local `.env`, and existing-volume setup. Export the values from the root `.env` before starting the backend.

| Task | From `frontend/` | From `backend/` |
| --- | --- | --- |
| Install dependencies | `npm ci` | `mvn dependency:go-offline` |
| Start development server | `npm run dev` | `mvn spring-boot:run` |
| Run tests | `npm test` | `mvn test` |
| Run lint | `npm run lint` | `mvn checkstyle:check` |
| Check formatting | `npm run format:check` | `mvn spotless:check` |
| Apply formatting | `npm run format` | `mvn spotless:apply` |
| Build and type-check | `npm run build` | `mvn package` |

GitHub Actions also runs `mvn verify` from `backend/` to combine tests, lint, the formatting check, and the build.

## Testing and local instances

- Use unit tests and programmatic checks to verify changes. Keep web-layer tests in process when possible. Do not open a browser or run browser-driven acceptance tests.
- Reuse the existing PostgreSQL, Redis, backend, and frontend instances when a check needs running services. Rebuild or restart the existing instances when necessary. Do not launch temporary service or application instances for verification. If a required instance is unavailable, run the independent checks and report which service-dependent checks you could not run.
- Use synthetic fixtures and isolate writes from existing application data. For PostgreSQL migration tests, use scratch schemas on the existing instance.

## Engineering conventions

- Choose the simplest standard approach that meets the requirements. Prefer built-in language, framework, and library features, and add custom logic or abstractions only when the task requires them.
- Organize `frontend/src/` by feature. Use `PascalCase.tsx` for React component files, `camelCase` for functions and variables, and `useSomething` for hooks.
- Organize `backend/src/main/java/` by feature with API, application, domain, and persistence or integration packages as needed. Use lowercase package names, `PascalCase` type names, and `camelCase` method and field names. Mirror package paths under `backend/src/test/java/`.
- Keep controllers thin and enforce business rules and permissions on the server. Store persistent data in PostgreSQL and use Redis as a disposable cache.
- Use plural `snake_case` table names and `snake_case` columns. Add schema changes in `backend/src/main/resources/db/migration/` as new Flyway files named `V<version>__<snake_case_description>.sql`. Never edit or renumber an applied migration.

## Guardrails

- Stay within the approved product scope. Visitors browse the catalog, users chat and create bots, and administrators manage users, bots, and LLM models. Changes to roles, permissions, payments, pricing, entity states, or business rules require an approved specification update.
- Reuse existing dependencies. Adding a direct third-party dependency or replacing a stack component requires explicit approval. Keep unrelated refactors out of the change.
- Keep secrets out of source and docs. Read local credentials from environment variables.
- BotHub's functionality must include intentional vulnerabilities for training. The [product specification](docs/product-specification.md) defines the approved list of intentional vulnerabilities.

## Definition of done

- The change meets the task and relevant specifications. Update affected documentation when behavior, API contracts, schema, or setup changes.
- Relevant tests, lint, and build checks pass where the project provides them. For documentation-only changes, check links and examples.
- Report the checks actually run, their results, and any checks that could not run.
