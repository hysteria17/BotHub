# Slice 9 implementation plan for password reset

**Status — Implemented.**

An active user can request a reset from **Sign in**, open a link from the local backend terminal, and set a new password. This workflow uses synthetic accounts and requires no mail server or email provider. [Release plan](plan.md#9-reset-a-forgotten-password) · [OpenAPI contract](openapi.yaml)

## 1. Configure token issuance and local delivery

1. Add a password-reset service within the existing `auth` feature. Use the application's `Clock` for issuance and expiration. Sign JWTs with a dedicated key and a fixed, server-selected algorithm. Include the account ID as a positive decimal string in `sub`, the stored email, `purpose: password_reset`, a cryptographically random `jti`, an `exp` 15 minutes after issuance, and a `password_state` tag. Compute the tag over the token ID and current password hash with an HMAC key derived separately from the signing key. Verify the signature and algorithm, claim values, and expiration before using the claims for lookups.
2. Keep terminal delivery off by default. When `BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED=true`, look up the submitted email case-insensitively and issue a link only for an active synthetic account. Build the link from a trusted local frontend origin, defaulting to `http://127.0.0.1:5173`, followed by `/reset-password#token=<JWT>`. Use `BOTHUB_PASSWORD_RESET_SIGNING_KEY` for the Base64-encoded HS256 key and require it when enabling issuance. Load it into the backend environment from the ignored root `.password-reset.env`. Use a dedicated terminal output path for the link. Keep JWTs, passwords, and submitted emails out of collected logs and error messages. [Local setup](../README.md#run-the-application) · [Logging](architecture.md#logging)

## 2. Add the reset API

Add constants to `AuthenticationRoutes` and declare both POST routes in `SessionSecurity`. An anonymous browser session is sufficient for CSRF. Validate `X-CSRF-TOKEN` against its session cookie before processing the JSON body. Reuse the existing request validation and Problem Details conventions. Send `Cache-Control: no-store` and `X-Request-ID` on API responses. [Security conventions](architecture.md#conventions-for-new-endpoints) · [API conventions](api-conventions.md#authentication-and-authorization)

| Operation | Implementation |
| --- | --- |
| `POST /api/v1/auth/password-reset/request` | Accept `email` using registration's email rules. Return the same `202` acknowledgment for every syntactically valid email and either flag setting. Send the link only through the local terminal as described above. |
| `POST /api/v1/auth/password-reset/confirm` | Accept `token`, `password`, and `passwordConfirmation`. Verify the submitted JWT and resolve the account from its verified `sub`. Apply registration's password rules and compare the passwords exactly. Commit the change and return `204` with an empty body. |

Use the shared `400`, `403`, and `415` responses for malformed or missing bodies, failed CSRF, and unsupported media types as specified in OpenAPI. Use `422 validation_failed` for invalid fields and `password_mismatch` at `/passwordConfirmation` for unequal passwords. During confirmation, use the same `invalid_reset_token` issue at `/token` for any token or account validity failure. [OpenAPI contract](openapi.yaml)

During confirmation, acquire `UserRepository.lockById` in the transaction and recheck account status, email, expiry, and the keyed password-state tag against the current stored hash. Compare the tags in constant time. Store the password with the existing salted `PasswordEncoder`. A committed change invalidates all reset links issued for the preceding hash, and a rollback leaves those links usable. The endpoint uses the existing user table and session handling.

## 3. Build the React flows

1. Add **Reset password** to `SignInForm` and open a public email form at `/request-password-reset`. Submit through `request` and `withCsrf` in `authApi.ts`. On `202`, show the generic acknowledgment. Provide a route back to **Sign in** and render email validation at the field.
2. Add `/reset-password` as a public route in `App.tsx`. Read `token` from the URL fragment on entry. When present, set the JWT in a hidden input named `token` and render **New password** and **Confirm password** with `autocomplete="new-password"`. For a missing token, display an invalid-link message and offer a new reset request. Keep JWTs out of browser storage and diagnostic output.
3. On submission, build the JSON confirmation request from the form's `token`, `password`, and `passwordConfirmation` values and send it with CSRF protection. Disable submission while confirmation is pending. Show matching field errors and return to **Sign in** after `204`. If confirmation reports an invalid token, clear the form and offer a new reset request. If the outcome is uncertain after a transport failure, show an error and let the user try signing in or request a new link. [API retry conventions](api-conventions.md#writes-concurrency-and-retries)

## 4. Verify and document the slice

- **API and JWT checks.** Use in-process MockMvc and an injectable clock and terminal output. Verify anonymous CSRF behavior, identical `202` responses, flag behavior, case-insensitive email lookup, and local delivery only for active accounts. Confirm a reset with a valid token and check that tampered, expired, wrong-purpose, and used tokens yield `422` with `invalid_reset_token`. Check the same result for blocked, deleted, or email-mismatched accounts. Assert the absence of tokens and passwords from collected logs.
- **PostgreSQL and sessions.** Use scratch schemas on the existing instance. Check rollback and concurrent confirmation using separate links issued for the same password. Confirm that committing a reset invalidates both links, the old password fails, and the new password works. Sign in from two sessions before the reset and verify that both can still access the account afterward. [PostgreSQL test setup](../README.md#run-the-postgresql-integration-tests)
- **React.** Use programmatic Vitest tests with mocked HTTP requests. Verify navigation from **Sign in**, the generic acknowledgment, and immediate rendering of the password form with the JWT from the fragment in the hidden input. Assert that opening the link issues no password-reset API request and that submitting sends the hidden input value in the JSON body. Check the missing-token and invalid-token states, password mismatch, duplicate submission suppression, and return to **Sign in** after `204`.
- **Release checks.** Run `mvn verify` in `backend/` and `npm run lint`, `npm run format:check`, `npm test`, and `npm run build` in `frontend/`. Update the README with the console setup and test instructions. Document the recovery behavior in the product specification and architecture. [Development checks](../README.md#development-checks)

## Implementation choices and verification

The backend uses JJWT 0.12.7 to sign and verify reset tokens with a dedicated HS256 key. The application service verifies the token during confirmation. The React code passes the token as a string.

Focused backend verification passed against the existing PostgreSQL instance, including password replacement, replay rejection, rollback, concurrent confirmation, and continued access from two existing sessions. Focused frontend tests, frontend lint, and the frontend build passed. The full suites still report the model authorization test failure, the catalog rendering test failure, and the `BotDetail.tsx` formatting failure reproduced on the original Git revision.
