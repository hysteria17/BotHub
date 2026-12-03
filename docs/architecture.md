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

**Implementation choice:** keep Spring Security for request filters, security context, and access rules. Use server-side sessions with secure, HTTP-only cookies as the default browser authentication. Custom authentication providers and JWT issuance/validation can be implemented within this setup when required; Spring Security does not prevent application-owned token logic. Keep CSRF protection enabled for state-changing cookie-authenticated requests. Derive administrator authority from the account's `is_admin` flag. Enforce ownership in application services.

The bootstrap administrator, registration, and sign-in share Spring Security's salted PBKDF2 encoder. This deviates from the educational password-storage exercise in the product specification. The application must remain local and use synthetic test data.

Sign-in rewards and username edits acquire a write lock on the same account row and commit changes before returning an account response. Sign-out invalidates the requesting session and expires its cookie.

Password reset uses a dedicated HS256 JWT supplied to the confirmation endpoint. The optional local terminal delivery is disabled by default. The password reset service verifies the token with JJWT and compares its keyed password-state tag under the same account lock as sign-in. Committing the new salted hash invalidates links issued for the preceding hash. The operation only changes the existing `users.password_hash` field. Existing authenticated sessions stay active. [Slice 9 implementation plan](slice-9-implementation-plan.md)

Bot management requires a valid session for an active account. On creation, the backend sets `bots.user_id` from the signed-in account. For regular users, the backend filters the management list by that owner ID and checks ownership on every management detail, update, and delete request. Administrators can list and manage all bots. The shared header’s **My Bots** link opens a list filtered to the session account before pagination. Administrators can switch to **All bots** from that page. Updates preserve the stored owner. [Bot management permissions](product-specification.md#bot-management)

### Conventions for new endpoints

Use the following conventions when adding endpoints. The migration is documented in the [security filter refactor plan](security-filter-refactor-plan.md).

- Define path constants in a feature's API package in a `*Routes` class modeled on `AuthenticationRoutes`. Use a `public final` class, `public static final String` constants, and a private no-argument constructor. Keep the class limited to path constants. Reuse the constants in Spring MVC mapping annotations and in `SessionSecurity`.
- Declare access explicitly in `SessionSecurity` with Spring path matchers and a final `anyRequest().denyAll()`. Use the same protected matchers for URL authorization and for scoping the common account filter. Enforce resource ownership in the application services.
- Run CSRF validation before account refresh and URL authorization. For requests with a session on protected routes, load the current account once at the security boundary and derive its authorities from the current database role. Keep the user ID in the session and the resolved `Account` in the request's security context. Controllers receive it through `@AuthenticationPrincipal`. Keep transactional rechecks where an operation needs to validate account state under a lock.
- Use the common Spring Security handlers and Problem Details for authentication and authorization failures. A missing session or deleted account yields `401 authentication_required` when authentication is reached. A blocked account or insufficient role yields `403 access_denied`. An unsafe request can receive `403 csrf_failed` first.

## Public catalog

The frontend loads the catalog and public bot details in parallel with the shared header’s session check. The header links home from every page and restores account navigation through `GET /api/v1/users/me`. Protected pages use the same result to determine what to render. The header uses the existing CSRF-protected sign-out request. The public catalog API reads only published bots. PostgreSQL applies literal, case-insensitive search before sorting and pagination. Each detail request joins the owner row to obtain the current public username.

The catalog paths are public. Spring MVC returns `405 Method Not Allowed` with `Allow` for unsupported methods that reach it. Unsafe requests pass through CSRF validation first.

Spring Cache stores the current page 0 with 25 items, ID ascending, and empty search as JSON in Redis. The entry contains public cards, pagination metadata, and the empty `q` value. It expires 60 seconds after it is stored, including for an empty page. Cache hits preserve the original expiration. Searches, other pages or sort orders, and detail requests read from PostgreSQL. Every HTTP response carries its own request ID and uses `Cache-Control: no-store`.

Publishing, unpublishing, deleting a published bot, or changing its public name or description switches to a new cache key after commit. Each backend start also starts with a new key. A read that overlaps a catalog write uses the key it started with, and Redis expires entries under retired keys using their normal TTL. The key switch works independently of Redis availability. Cache read or fill failures fall back to PostgreSQL and log a warning without exception details. The Redis connection and command timeouts are both 250 milliseconds.

## Basic chat

An active account can open a published bot’s chat and select any saved model. The selector exposes model IDs, names, and prices in whole Botties. Chat history belongs to the requesting account, including for administrators. A read uses a PostgreSQL repeatable-read snapshot for publication, the saved model selection, and the requested history page. An empty read creates no records.

The local backend uses an in-memory send slot per account and bot, and PostgreSQL enforces one conversation per pair. Admission and completion share an in-memory coordinator per account across bots. Both transactions first lock the account row used for sign-in rewards. Admission then takes shared locks on the bot and model, captures the system prompt and provider settings including the price, and checks the committed balance less any outstanding holds. It saves the user message and selection only if the account can cover the price. The backend records the temporary hold before releasing the coordinator. Account reads show the committed balance, including amounts held for active sends.

The synchronous provider call uses the captured context and runs outside the transaction and account coordinator. The 60-second deadline covers the response body and validation. A second short transaction saves a valid assistant reply and deducts the captured price from the current balance. The coordinator releases the hold before another send can check its available funds. Provider errors and timeouts preserve the accepted user message and selection, release the hold, and leave the balance unchanged. A failed completion rolls back both the reply and the deduction. PostgreSQL retains the committed balance across restarts, and the process holds only active sends.

Deleting a model clears live references through the foreign keys while preserving recorded assistant model names. An in-flight reply can still commit with its original model name and a cleared reference. Deleting a bot cascades to its chat histories. Unpublishing hides its chats while allowing accepted sends to finish.

The chat page follows pagination for both history and models. It updates the displayed balance from the successful send response and reloads the current account and history after unsuccessful sends or an explicit refresh. Subsequent submissions require user action. A chat sign-in redirect carries the local chat path through sign-in and registration.

## Saved test cards and simulated purchases

The Account page shows the current balance in both **Profile** and **Payment methods**. Payment reads and writes require an active session. Each card query is scoped to the session account, including for administrators. Card responses expose a masked number and omit the CVC. Details include the expiration fields. PostgreSQL stores the synthetic values in `payment_cards` and cascades account deletion to its cards.

The fixed package catalog supplies both the displayed USD prices and purchase amounts. A purchase transaction locks the account row used for chat charges and sign-in rewards, verifies that the account is active, and then takes a write lock on the selected card using its ID and owner. Card edits and deletes take the same card lock. An edit applies its merge patch to the latest committed card. If deletion commits first, checkout returns `404` without crediting the balance. If checkout locks the card first, its credit can commit before deletion. PostgreSQL stores the resulting balance as the only purchase write. A credit that would exceed the integer range returns `409`.

The purchase response carries the committed balance to the Account page. Checkout allows one pending confirmation at a time. After an uncertain outcome it reads `GET /api/v1/users/me` before enabling another confirmation. The refreshed balance can include other account activity, so the interrupted outcome remains uncertain.

## Logging

Use the shared `http_request` event for request completion, including security rejections and validation errors. Log the method, normalized route, status, duration, and request ID. Include the actual Problem Details code as `problem` when available. Use the Spring MVC route template when available. Use `[unmatched]` when MVC supplies no template, including for requests rejected before MVC.

Emit domain events in the feature where the outcome is known. Record successful transactional writes after commit. Account events cover registration, sign-in, rewards, username changes, and sign-out. Model events cover successful list and detail operations, committed model writes, and connection-test outcomes. The server-generated request ID links these events and the request log to the `X-Request-ID` response header.

Application log fields use internal account and model IDs and omit emails, usernames, credentials, tokens, cookies, request bodies, query strings, bot content, model settings, provider payloads, and submitted card fields. The PostgreSQL driver omits detailed server error fields from exception messages so that duplicate-key diagnostics omit email addresses, bot names, and model identifiers. See the [console format settings](../README.md#backend-logs).

## API

Follow the [API conventions](api-conventions.md) for versioning, HTTP methods, JSON representations, errors, collection queries, authentication, and retries.

The [OpenAPI contract](openapi.yaml) defines password reset, the chat selector, paginated history, synchronous send, sanitized provider errors, saved cards, and simulated purchases.

## Database and state

Use PostgreSQL with the schema described in [`entity-domain-model.md`](entity-domain-model.md): identity `BIGINT` keys, plural table names, and UTC instants in `TIMESTAMPTZ`. Apply schema changes through ordered Flyway migrations. Hibernate validates the migrated schema at startup; do not use automatic schema mutation outside disposable local experiments.

## Local environment

Local development is the supported environment. Run the React frontend, Spring Boot backend, and Ollama on the host. Run PostgreSQL and Redis with Podman Compose using the [local infrastructure setup](../README.md#local-infrastructure). Configure the backend to call Ollama's OpenAI-compatible API.

The scaffold uses Node.js 24, JDK 25, Spring Boot 4.1, and Maven. The Vite development server and Spring Boot bind to loopback. Vite proxies `/api` to the backend during development.

Use synthetic test data in the local setup.

## Decisions and remaining choices

- **Confirmed:** React, Java/Spring Boot, Hibernate, PostgreSQL, Redis cache, local Ollama with its OpenAI-compatible API, host-run frontend/backend, Compose-run PostgreSQL/Redis, and local-only use.
- **Recommended defaults:** TypeScript/Vite, Spring Data JPA, layered feature packages, Spring Security with sessions, REST/JSON, Problem Details, and Flyway. JWT authentication can be added as application-owned logic if required.
- **Still to define during implementation:** metrics, backups, and endpoint contracts for later workflows.
