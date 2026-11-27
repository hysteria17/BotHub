# Slice 1 implementation plan for administrator sign-in

> **Completed.** All work described in this implementation plan is complete. Do not
> refer to this file for implementation work.

On a fresh local PostgreSQL database, Flyway creates the first administrator. The administrator signs in through React and reaches a protected page that can restore the account on reload. Registration, sign-out, profile editing, and recurring login rewards belong to slice 2. [Release plan](plan.md#1-sign-in-as-the-initial-administrator) · [OpenAPI contract](openapi.yaml)

## 1. Create and seed the users table

1. Add `backend/src/main/resources/db/migration/V1__create_users.sql`. Create the `users` table with a `BIGINT` identity key, a case-insensitive unique email index on `LOWER(email)`, a non-blank username check, a password hash, administrator and blocked flags, a non-negative Bottie balance, and a `TIMESTAMPTZ` reward timestamp. Map the table with JPA and keep Hibernate schema validation enabled. [Users domain model](entity-domain-model.md#users)
2. Read `BOTHUB_BOOTSTRAP_ADMIN_EMAIL` and `BOTHUB_BOOTSTRAP_ADMIN_PASSWORD` from the backend environment when V1 runs. Validate the email and require a non-empty password. Generate a random non-blank public username. Use Spring Security's salted PBKDF2 encoder for bootstrap and sign-in. This is a slice 1 implementation deviation from the educational password-storage exercise. Keep credential values out of source control, logs, and startup errors. [Product specification](product-specification.md#registration-sign-in-and-sign-out)
3. Register a Java Flyway callback scoped to V1's `AFTER_EACH_MIGRATE` event. On Flyway's migration connection, use a parameterized insert to create one account with `is_admin = true`, `is_blocked = false`, `150` Botties, and the initial reward timestamp. Verify that schema creation and seeding roll back together when bootstrap fails. Flyway's migration history prevents the seed from running again, so later starts preserve the original account and work without the bootstrap variables. [Flyway Java callbacks](https://documentation.red-gate.com/fd/api-hooks-277579366.html)
4. Update the README's local setup instructions when implementing this slice. Document the two variable names, synthetic credentials in the ignored root `.env`, and the first-start and restart behavior.

## 2. Implement session authentication and the API

Use the approved `spring-boot-starter-security` dependency with the servlet container's server-side sessions. Keep the security configuration and endpoint controllers focused on HTTP handling. Put credential verification and account lookup in the application layer. [Authentication architecture](architecture.md#authentication-and-authorization)

| Operation | Implementation |
| --- | --- |
| `GET /api/v1/auth/csrf-token` | Make the endpoint public. Issue a token bound to the current session and initialize an anonymous session when needed. |
| `POST /api/v1/auth/login` | Check `X-CSRF-TOKEN` before processing credentials. Look up email case-insensitively and use the password exactly as entered. Give unknown, incorrect, and blocked sign-in attempts the same `401 invalid_credentials` response. On success, rotate the session ID, invalidate the old CSRF token, store the authenticated identity in the session, and return the account. |
| `GET /api/v1/users/me` | Resolve the account ID from the authenticated session and read the current user record from PostgreSQL. Return `id` as a decimal string, `username`, and the persisted `isAdmin` flag. Return `401 authentication_required` for an unusable session or missing account and `403 access_denied` for an account blocked after sign-in. |

Use the contract's host-only `JSESSIONID` cookie with `Path=/api/v1`, `HttpOnly`, `SameSite=Lax`, and `Secure` over HTTPS. Use `Cache-Control: no-store` for the three operations. Map security-filter and request-parsing failures to the documented JSON Problem Details, including the session challenge on `401` and field pointers on `422`. [OpenAPI contract](openapi.yaml) · [API conventions](api-conventions.md#authentication-and-authorization)

## 3. Build the React sign-in flow

1. Add a feature for sign-in with labeled email and password inputs, a submit button, and an accessible error message. Use relative `/api/v1` URLs through the existing Vite proxy. Keep the CSRF token in memory and let the browser manage the session cookie.
2. Fetch a CSRF token before submitting credentials. While submitting, prevent duplicate requests. Show a safe sign-in error for invalid credentials. If the CSRF check fails, obtain a new token and let the user resubmit.
3. Use `/sign-in` for the form and `/admin` for the minimal protected view. On reload or direct navigation to `/admin`, call `GET /api/v1/users/me` before rendering the administrator view. Show the account's username when `isAdmin` is true. Send an unauthenticated visitor to `/sign-in`, show an access-denied state when the account lacks access, and offer a retry if the session check fails because of a network or server error.

## 4. Write automated tests

Write and run these tests as part of the slice. Use synthetic fixtures and the project's existing JUnit, Spring Boot test support, and Vitest.

- **Backend authentication.** Add JUnit tests for successful sign-in with a case-insensitive email match, password verification, and the same credential failure for unknown, incorrect, and blocked accounts. Cover current-account lookup and changes to the persisted administrator and blocked flags after sign-in.
- **HTTP contract.** Test all three endpoints through Spring's web and security configuration with MockMvc. Verify that login rotates the session ID and invalidates the pre-login CSRF token, and that the token endpoint provides a fresh token after sign-in. Cover missing or invalid CSRF tokens and sessions, and assert the documented status codes, Problem Details bodies, cache headers, and `401` challenge. [OpenAPI contract](openapi.yaml)
- **PostgreSQL migration.** Run the opt-in integration tests in scratch schemas on the existing local PostgreSQL instance. Assert that V1 creates the expected constraints and exactly one active administrator. Verify that invalid bootstrap configuration rolls back V1 and that rerunning Flyway with changed or omitted bootstrap values preserves the original account, username, and credentials. [PostgreSQL test instructions](../README.md#run-the-postgresql-integration-tests)
- **React sign-in.** Add Vitest tests with mocked API responses for fetching a CSRF token before login, refreshing a rejected token before the user retries, showing a credential error, and deciding what to render on `/admin` for an administrator, an unauthenticated visitor, and a user without access. Use the existing test setup for flow logic and rendered output.

## 5. Run repository checks

Run `mvn verify` from `backend/` and `npm run lint`, `npm run format:check`, `npm test`, and `npm run build` from `frontend/`. Run the PostgreSQL integration tests against the existing instance when available. Record the checks run and their results. [Development checks](../README.md#development-checks)
