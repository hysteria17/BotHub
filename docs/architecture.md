# BotHub Architecture

**Status:** Working proposal. Confirmed product constraints and recommended implementation choices are labeled separately.

## System and stack

BotHub is a React web client backed by a Java service. The server owns business rules, access checks, persistence, and calls to configured OpenAI-compatible endpoints. Ollama provides the local endpoint for the first integration.

| Area | Choice |
|---|---|
| UI | React + TypeScript, built with Vite |
| API | Java + Spring Boot, Spring Web |
| Persistence | PostgreSQL + Hibernate through Spring Data JPA |
| Cache | Redis, disposable cache only |
| Schema migrations | Flyway versioned SQL migrations |
| API errors | HTTP status codes with RFC 9457 Problem Details |

PostgreSQL is the source of truth for accounts, bots, models, conversations, messages, balances, promo codes, and saved synthetic test cards. Do not keep important state only in Redis. The proposed dependency versions should follow the current supported Spring Boot and Node.js LTS releases when implementation begins.

## Project structure and layers

Recommended repository layout:

```text
frontend/                 React application
backend/                  Spring Boot application
  src/main/java/...       feature packages, each with API, application, domain, persistence/integration code
  src/main/resources/db/migration/  Flyway SQL migrations
docs/                     product, domain, and architecture documentation
docker-compose.yml        Podman Compose file for local PostgreSQL and Redis
```

Keep HTTP controllers thin. Put use cases and business rules in the backend; keep database and LLM-provider details behind repository/client interfaces. The frontend renders data and gathers input, but does not enforce permissions or business rules.

## Authentication and authorization

**Product requirements:** visitors can browse published bots; users sign up and sign in with email/password; one `is_admin` flag grants admin capabilities; blocked users cannot sign in or use authenticated features. The server enforces ownership and admin access.

**Implementation choice:** keep Spring Security for request filters, security context, and access rules. Use server-side sessions with secure, HTTP-only cookies as the default browser authentication. Custom authentication providers and JWT issuance/validation can be implemented within this setup when required; Spring Security does not prevent application-owned token logic. Keep CSRF protection enabled for state-changing cookie-authenticated requests. Add role checks from the account's `is_admin` flag and ownership checks in application services.

The bootstrap administrator, registration, and sign-in share Spring Security's salted PBKDF2 encoder. This deviates from the educational password-storage exercise in the product specification. The application must remain local and use synthetic test data.

Protected account operations read the current blocked flag. Protected writes check the session and account before CSRF. Sign-in rewards and username edits acquire a write lock on the same account row and commit changes before returning an account response. Sign-out invalidates the requesting session and expires its cookie.

Bot management requires a valid session for an active account. On creation, the backend sets `bots.user_id` from the signed-in account. For regular users, the backend filters the management list by that owner ID and checks ownership on every management detail, update, and delete request. Administrators can list and manage all bots. Updates preserve the stored owner. [Bot management permissions](product-specification.md#bot-management)

## Logging

The backend logs API completions, account outcomes, and model outcomes through SLF4J. A server-generated request ID links the response header to the request log and the account or model events produced during that request. The request log uses route templates or known static routes. Registration, reward, username change, and model write success events are emitted after the transaction commits. A model outcome records success or failure and includes a stable failure code when applicable. Model and bot detail routes use the `/api/v1/models/{modelId}` and `/api/v1/bots/{botId}` templates, including requests that security rejects before handler mapping.

Application log fields use internal account and model IDs and omit emails, usernames, credentials, tokens, cookies, request bodies, query strings, bot content, model settings, and provider payloads. The PostgreSQL driver omits detailed server error fields from exception messages so that duplicate-key diagnostics omit email addresses, bot names, and model identifiers. See the [console format settings](../README.md#backend-logs).

## API

Follow the [API conventions](api-conventions.md) for versioning, HTTP methods, JSON representations, errors, collection queries, authentication, and retries.

Chat requests may wait up to the specified 60 seconds for the model. Return a timeout or sanitized provider error to the client. Persist conversation history according to the product specification.

## Database and state

Use PostgreSQL with the schema described in [`entity-domain-model.md`](entity-domain-model.md): identity `BIGINT` keys, plural table names, and UTC instants in `TIMESTAMPTZ`. Apply schema changes through ordered Flyway migrations. Hibernate validates the migrated schema at startup; do not use automatic schema mutation outside disposable local experiments.

## Local environment

Local development is the supported environment. Run the React frontend, Spring Boot backend, and Ollama on the host. Run PostgreSQL and Redis with Podman Compose using the [local infrastructure setup](../README.md#local-infrastructure). Configure the backend to call Ollama's OpenAI-compatible API.

The scaffold uses Node.js 24, JDK 25, Spring Boot 4.1, and Maven. The Vite development server and Spring Boot bind to loopback. Vite proxies `/api` to the backend during development.

Use synthetic test data in the local setup.

## Decisions and remaining choices

- **Confirmed:** React, Java/Spring Boot, Hibernate, PostgreSQL, Redis cache, local Ollama with its OpenAI-compatible API, host-run frontend/backend, Compose-run PostgreSQL/Redis, and local-only use.
- **Recommended defaults:** TypeScript/Vite, Spring Data JPA, layered feature packages, Spring Security with sessions, REST/JSON, Problem Details, and Flyway. JWT authentication can be added as application-owned logic if required.
- **Still to define during implementation:** metrics and backups, endpoint contracts for later slices, and concurrent balance updates for model requests.
