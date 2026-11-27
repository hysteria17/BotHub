# Slice 2 implementation plan for registration and account management

> **Completed.** All work described in this implementation plan is complete. Do not
> refer to this file for implementation work.

A visitor registers, signs in with the shared form, and opens a protected account page. Active users can see their Bottie balance, edit their public username, and sign out. Administrators can use the account page and still reach `/admin`. [Release plan](plan.md#2-register-sign-in-and-sign-out) · [OpenAPI contract](openapi.yaml)

## 1. Implement registration and account writes

1. Use the existing `users` table and its case-insensitive email index. Add account creation and username editing to the authentication feature. The columns and constraints from V1 cover this slice. [Users domain model](entity-domain-model.md#users)
2. Reuse the sign-in email validator for registration. Require an email and two non-empty password strings that match exactly, including whitespace. Accept only the three documented fields. Use the existing password encoder and the same random username generation approach as the bootstrap administrator. Persist an active regular account with 150 Botties and the current reward instant in one transaction. Use the database index as the authority for uniqueness. Translate a violation of that specific index into `409 email_already_registered`, including when concurrent registrations differ only in email casing. [Registration requirements](product-specification.md#registration-sign-in-and-sign-out)
3. Run sign-in reward handling in a transaction. Lock the matching account row, verify the credentials and blocked flag, then compare the current UTC instant against `last_daily_reward_at`. At exactly 24 elapsed hours or later, add 50 Botties and store the new reward instant in the same transaction. Return the resulting balance only after the transaction succeeds. Use a controllable clock in tests. Coordinate username writes with the same row lock so concurrent edits and sign-ins preserve each other's updates. [Botties rules](product-specification.md#9-botties-and-payments)
4. Resolve the username update target from the session principal. Verify that the account is active and apply the merge patch in one transaction. An empty object preserves the username. Reject `null`, empty and whitespace-only usernames, and unknown fields such as `id`. Persist a valid username as submitted and allow the same value on multiple accounts.

## 2. Wire the API and session behavior

Keep HTTP parsing and session handling in the API and security layers. Use the existing Problem Details format with the documented `401` challenges and `422` field pointers. Send `Cache-Control: no-store` for all six operations. [API conventions](api-conventions.md) · [OpenAPI contract](openapi.yaml)

| Operation | Implementation |
| --- | --- |
| `GET /api/v1/auth/csrf-token` | Reuse the endpoint to obtain a token for the anonymous or authenticated browser session. |
| `POST /api/v1/auth/register` | Validate the session-bound CSRF token before processing input. Return `201` with the created account and its `Location`. Preserve the caller's session so the visitor can sign in separately. |
| `POST /api/v1/auth/login` | Keep the existing credential error for unknown, incorrect, and blocked accounts. After a successful transaction, rotate the session ID, invalidate the old CSRF token, and return the current account including `bottiesBalance`. |
| `GET /api/v1/users/me` | Return the persisted account and balance for any active signed-in user. Reuse this response on reload to restore the account page and the administrator view. |
| `PATCH /api/v1/users/me` | Accept `application/merge-patch+json` and return the updated account. Apply the same ownership rule to regular users and administrators. |
| `POST /api/v1/auth/logout` | Require an active authenticated session and its CSRF token. Invalidate that server-side session and return `204` with `Set-Cookie` expiring `JSESSIONID` on `/api/v1` using the contract's cookie attributes. |

Order the protected write checks so session authentication runs before CSRF. An ended session must return `401 authentication_required` even if its former token is sent. Check the persisted blocked flag before allowing protected operations. Return `403 access_denied` for a blocked account with an existing authenticated session and `403 csrf_failed` for an active session with a missing or invalid token. Keep token-first validation on registration and sign-in. [Authentication architecture](architecture.md#authentication-and-authorization)

## 3. Build the React account flow

1. Add a `/register` page linked from `/sign-in`. Use labeled email, password, and confirmation fields. Show field errors and the duplicate-email message using the API's problem codes. After `201`, send the visitor to `/sign-in` with a registration confirmation and clear the password fields.
2. Reuse the sign-in form. After sign-in, send regular users to `/account` and administrators to `/admin`, with a link to `/account` from the administrator view. Restore the protected account page through `GET /api/v1/users/me` on direct navigation and reload. Route `401` to `/sign-in`, show access denied on `403`, and provide a retry for network or server errors.
3. Display the current username and Bottie balance on `/account`. Submit name edits as a merge patch and refresh the displayed account from the response. Render the public username as text. Keep user input available when validation fails.
4. Add **Sign out** to both protected views. Send a token-bound `POST` and navigate to `/sign-in` after `204` or when `401` indicates the session has already ended. Clear local account and CSRF state when the session ends. Teach the shared API client to handle an empty `204` response and obtain a fresh token after sign-in. For a rejected CSRF token, allow the user to retry with a fresh token. Prevent duplicate submissions while a write is pending.

## 4. Verify the slice

- **Application tests.** Cover case-insensitive sign-in, failed and blocked sign-ins, and rewards at just under 24 hours, exactly 24 hours, and beyond 24 hours. Assert that failed and ineligible attempts preserve the balance and reward timestamp. Cover generated usernames and the initial balance, timestamp, and account flags.
- **HTTP tests.** Extend `AuthenticationHttpTest` with the new endpoints using MockMvc. Exercise registration success and failures, shared account response fields, username patch validation, owner-only updates, and CSRF and authentication precedence. Cover an account blocked after sign-in and an active regular user reading their account. Assert the logout status, empty body, cookie expiry attributes, rejection of the ended session with its former token, preservation of another session, and successful sign-in again. Keep the existing checks for administrator sign-in and CSRF token rotation. [OpenAPI contract](openapi.yaml)
- **PostgreSQL tests.** Use synthetic fixtures in scratch schemas on the existing instance. Cover a concurrent case-insensitive registration collision, two concurrent eligible sign-ins yielding one 50-Bottie reward, and a username edit concurrent with a reward that preserves both changes. Verify username persistence across sign-ins and allow duplicate usernames. Document how to run the new opt-in tests alongside the bootstrap tests. [PostgreSQL test setup](../README.md#run-the-postgresql-integration-tests)
- **React tests.** Use Vitest and mocked API responses for registration followed by sign-in, role-based navigation, protected account restoration, editing success and errors, and sign-out with an empty response. Verify that session or CSRF failures produce the documented UI states. Use rendered output and programmatic checks.
- **Repository checks.** Run `mvn verify` from `backend/` and `npm run lint`, `npm run format:check`, `npm test`, and `npm run build` from `frontend/`. Run the opt-in PostgreSQL tests when the existing instance is available. Record results and any service-dependent checks that could not run. [Development checks](../README.md#development-checks)

## Implementation assumption and open decision

Registration and sign-in share the existing Spring Security PBKDF2 encoder so accounts from both slices can use the same sign-in path. The architecture records the existing deviation from the educational password-storage exercise. The timing and design of that exercise remain open in the release plan. [Authentication architecture](architecture.md#authentication-and-authorization) · [Open decisions](plan.md#implementation-order-and-open-decisions)

## Verification results

- Backend `mvn verify` passed 15 unit and in-process HTTP tests, the JAR build, Checkstyle, and Spotless.
- All six opt-in PostgreSQL tests passed in scratch schemas on the existing local instance. They covered bootstrap behavior and concurrent account writes.
- Frontend lint, formatting, 21 Vitest tests, and the production build passed.
