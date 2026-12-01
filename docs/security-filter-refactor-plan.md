# Security filter refactor plan

**Status — Planned.**

Use Spring Security path matchers and role rules for API access, refresh the current account once at the security boundary, and pass the resolved account to controllers through `@AuthenticationPrincipal`. Allow CSRF validation to reject unsafe requests before account and role checks. [Architecture](architecture.md#authentication-and-authorization) · [API conventions](api-conventions.md#authentication-and-authorization) · [OpenAPI contract](openapi.yaml)

## 1. Declare API access in `SessionSecurity`

Build standard `PathPatternRequestMatcher` instances from the existing controller path constants. Use the same protected matchers to scope the account filter and to configure URL authorization. Keep explicit path patterns so new route families require an access rule. Keep the final `anyRequest().denyAll()` rule. Paths in the table are relative to `/api/v1`.

| Access | Paths | Spring Security rule |
| --- | --- | --- |
| Public | `/auth/csrf-token`, `/auth/login`, `/auth/register`, `/catalog/bots`, `/catalog/bots/{botId}` | `permitAll()` |
| Administrator | `/models`, `/models/test-connection`, `/models/{modelId}` | `hasRole("ADMIN")` |
| Active signed-in account | `/users/me`, `/auth/logout`, `/bots`, `/bots/{botId}`, `/chat-models`, `/bots/{botId}/conversations/current`, `/bots/{botId}/conversations/current/messages`, `/payment-cards`, `/payment-cards/{paymentCardId}`, `/bottie-packages`, `/bottie-purchases` | `authenticated()` |

Keep resource ownership checks in the application services. Bot management still distinguishes owners from administrators. Chats and saved cards remain scoped to the caller, including administrators where the current contract requires it. [Product specification](product-specification.md#3-roles-and-capabilities)

## 2. Refresh the account after CSRF

1. Replace `ProtectedAccountFilter` with a `FreshAccountFilter` that receives the protected matcher from `SessionSecurity`. Instantiate it only in the Spring Security filter chain, immediately before `AuthorizationFilter`. At that point `CsrfFilter` has already run, and `ExceptionTranslationFilter` can handle exceptions from the account lookup. Let anonymous requests proceed to URL authorization. Reject an authenticated session with an invalid principal using `AuthenticationCredentialsNotFoundException`.
2. For an active account, install a new security context for the current request with the resolved `Account` as principal and `ROLE_ADMIN` only when the current database flag grants it. Keep the session principal as a numeric ID. Avoid mutating the session's shared context or saving the enriched context back to the session. Role changes then take effect on the next protected request, including in existing sessions.
3. Reuse `AccountAuthentication.currentAccount(userId)` for the lookup. Let the configured authentication entry point render `401 authentication_required` with the session challenge for a deleted account. Let the configured access denied handler render `403 access_denied` for a blocked account. Both handlers return the existing Problem Details format. An unsafe request with a missing or invalid CSRF token may now return `403 csrf_failed` first.
4. Read the resolved principal in the protected controllers. Pass `Account` to bot management, use its ID for chat, payment, model writes, and logout, and reuse it in `GET /users/me`. Remove the feature-specific account attributes. Keep transactional account checks for operations that already recheck the account under a lock.

## 3. Simplify route logging and model audit

1. Keep the MVC route template as the first choice in `ApiRequestLoggingFilter`. For responses that bypass MVC, resolve a known template using the same declared path patterns and Spring matcher instances. Prefer literal paths over overlapping variable templates, such as `/models/test-connection` over `/models/{modelId}`. Keep `[unmatched]` for unknown paths and retain request IDs, status, and timing.
2. Feed model audit from the resolved template and HTTP method. Give the model audit code access to the request's problem code through common request diagnostics, so security errors no longer call `ModelRequest`. Capture the actor ID for audit before Spring clears the security context. For a CSRF rejection, record the numeric user ID from the session principal when one is available. Use that ID for audit attribution only and skip the account lookup for the rejected request.
3. Remove each feature's manual URI matching once its security and logging callers have migrated. Keep controller path constants and model-specific event handling. Preserve existing model event names and stable reason codes, including rejections before MVC.

## 4. Update contracts and verify

- Update the architecture and API conventions to describe CSRF precedence. In OpenAPI, revise `ProtectedWriteForbidden`, `AdminWriteForbidden`, and any endpoint-specific wording that assumes an active account before CSRF. Keep the current problem codes and response schemas. [Architecture](architecture.md#authentication-and-authorization) · [API conventions](api-conventions.md#authentication-and-authorization) · [OpenAPI contract](openapi.yaml)
- Update the existing in-process HTTP tests. Check unsafe requests with a missing or invalid CSRF token, then exercise missing, expired, deleted, blocked, regular, and administrator sessions with valid CSRF or a read request. Confirm role changes apply to an existing session. Cover public catalog access, protected management routes, default denial, and existing ownership checks.
- Verify that public requests and CSRF-rejected writes skip the account lookup. Verify that denied requests retain normalized route templates and that model audit records the expected request ID, actor ID when available, and problem code. Check that successful writes and sign-out continue to work with the request-scoped principal.
- Run `mvn verify` from `backend/`. Use MockMvc and synthetic fixtures. Reuse existing service instances for any service-dependent checks and record any checks that could not run. [Development checks](../README.md#development-checks)
