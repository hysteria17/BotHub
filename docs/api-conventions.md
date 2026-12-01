# BotHub API Conventions

**Status** — Proposed defaults for the BotHub HTTP API. The [product specification](product-specification.md) defines product behavior and access rules.

## Endpoint contracts

Use [OpenAPI 3.1.2](https://spec.openapis.org/oas/v3.1.2.html) in YAML. Add each slice's HTTP operations to [the API contract](openapi.yaml) before implementing them. Specify request and response schemas, access requirements, relevant headers, and error responses.

## Paths and versioning

- Use `/api/v1` as the base path. Use plural nouns in lowercase `kebab-case` for collection segments, with no trailing slash. The generic forms are `/api/v1/{resources}` and `/api/v1/{resources}/{id}`.
- For new endpoints, share the feature's `*Routes` path constants between controller mappings and Spring Security matchers. Declare the intended access in `SessionSecurity` and document it in OpenAPI. [Conventions for new endpoints](architecture.md#conventions-for-new-endpoints)
- Use `lowerCamelCase` for JSON properties and query parameters. Use UTF-8 JSON with `application/json` for ordinary request and response bodies. Return a single resource as a JSON object and a paginated collection with the envelope below. A `204` response has no body.
- Keep backward-compatible additions in `v1`. For example, adding an optional request field or a response field is compatible when existing behavior is preserved and clients ignore unknown response fields. Use a new major path version for breaking changes such as removing a field, changing its type, or adding a required request field.

The server sets `X-Request-ID` on API responses to help correlate a response with backend logs. This opaque identifier is generated independently for each request.

## Errors and HTTP status

Return [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457.html) as `application/problem+json` for API errors, including errors raised by authentication and request parsing. Use stable `type` URI references under `/problems/` for application-defined errors. Include `title`, `status` matching the HTTP status, a stable `code` in `snake_case`, and a safe, human-readable `detail`. Clients branch on `code` and use `detail` for display. Exclude secrets, stack traces, and raw provider responses.

For input validation, include an `errors` array of issues. Each issue has `location` (`body`, `query`, `path`, or `header`), a machine-readable `code`, and a human-readable `message`. Identify body fields with a JSON Pointer in `pointer` and other inputs by `parameter`.

```json
{
  "type": "/problems/validation-failed",
  "title": "Validation failed",
  "status": 422,
  "code": "validation_failed",
  "detail": "Correct the invalid fields and try again.",
  "errors": [
    {
      "location": "body",
      "pointer": "/name",
      "code": "required",
      "message": "Name is required."
    }
  ]
}
```

| Status | Use |
| --- | --- |
| `200 OK` | Successful request with a response body. |
| `201 Created` | Resource created. Include its URI in `Location`. |
| `204 No Content` | Successful request with no response body. |
| `400 Bad Request` | Malformed JSON, invalid path or query parameters, or missing or malformed request metadata unless a more specific status applies. |
| `401 Unauthorized` | A protected request lacks a valid session. |
| `403 Forbidden` | Access denied for the authenticated caller, or a required CSRF check failed. |
| `404 Not Found` | The resource does not exist or its existence is hidden under its access rules. |
| `405 Method Not Allowed` | The resource does not support the method. Include `Allow`. |
| `409 Conflict` | The request conflicts with current state, such as a uniqueness conflict or insufficient Botties. |
| `412 Precondition Failed` | The supplied `If-Match` fails. |
| `415 Unsupported Media Type` | The request body uses an unsupported media type. |
| `422 Unprocessable Content` | The request body is syntactically valid but fails validation, or an idempotency key is reused for a different request. |
| `428 Precondition Required` | A required `If-Match` is missing. |
| `500 Internal Server Error` | Unexpected server failure. |
| `502 Bad Gateway` / `504 Gateway Timeout` | Model provider failure or invalid response / model provider timeout, respectively. |

See [HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110.html) and [RFC 6585](https://www.rfc-editor.org/rfc/rfc6585.html#section-3) for status and header semantics.

## Collection queries

- Use zero-based `page` (default `0`) and `pageSize` (default `25`, range `1`–`100`). Return `{ "items": [], "page": 0, "pageSize": 25, "hasNext": false }` for an empty first page. A page beyond the end also returns `200` with empty `items` and `hasNext: false`, echoing the requested page.
- Use named query parameters for filters, with different filters combined using AND. Declare supported filters and value formats in the collection contract. Apply filters before sorting and pagination.
- Use comma-separated sort fields in priority order, with ascending order by default and a leading `-` for descending order, as in `sort=-createdAt,id`. Allow only documented sort fields. Document each collection's default order and append `id` ascending as a tie-breaker when omitted. Sort nullable fields with nulls last. Return `400` for unknown parameters, invalid values, or unsupported sort fields.

## Data formats

| Value | JSON representation |
| --- | --- |
| Timestamp | [RFC 3339](https://www.rfc-editor.org/rfc/rfc3339.html) string. Accept explicit offsets on input and emit UTC with `Z`, e.g. `"2026-01-01T12:30:00Z"`. |
| Calendar date | `YYYY-MM-DD` string, e.g. `"2026-01-01"`. |
| BotHub resource ID | Positive decimal string, e.g. `"123"`. Use the same form in paths and query parameters. Clients treat IDs as opaque strings so PostgreSQL `BIGINT` values round-trip through JavaScript. |
| Botties | Integer count of whole Botties, e.g. `200`. |
| Fiat money | Object with integer `amountMinor` and uppercase ISO 4217 `currency`, e.g. `{ "amountMinor": 500, "currency": "USD" }` for USD 5. Keep the amount within JavaScript's safe integer range. |

## Authentication and authorization

- Group authentication operations under `/api/v1/auth`. Use `POST /api/v1/auth/login` to sign in and `GET /api/v1/auth/csrf-token` to obtain a CSRF token.
- Use the [architecture's browser session](architecture.md#authentication-and-authorization). The server issues an opaque session ID in a host-only `Set-Cookie` with `HttpOnly`, `Secure` over HTTPS, and `SameSite=Lax`. The browser sends it in `Cookie`. Require a CSRF token in `X-CSRF-TOKEN` for unsafe browser requests covered by CSRF protection, including sign-in. The API uses JSON errors and the frontend handles sign-in navigation.
- At the authentication check, a missing, invalid, or expired session on a protected request produces `401` with code `authentication_required` and `WWW-Authenticate: Session realm="BotHub"`. `Session` is the BotHub-specific challenge for obtaining a session cookie through sign-in. An authenticated caller denied access gets `403` with code `access_denied` unless the resource's access rules call for `404`. A failed CSRF check returns `403` with code `csrf_failed`. [HTTP authentication and challenge semantics](https://www.rfc-editor.org/rfc/rfc9110.html#name-http-authentication)
- For unsafe endpoints, document `403 csrf_failed` when CSRF protection applies. A missing or invalid CSRF token produces this response before the session, account, or role is checked. [Security filter refactor plan](security-filter-refactor-plan.md#2-refresh-the-account-after-csrf)

## Writes, concurrency, and retries

- `GET` and `HEAD` are read-only. `PUT` replaces all client-writable state at the target URI. Omitted optional writable fields are cleared or reset to their documented defaults. Creation via `PUT` requires explicit support in the resource contract. Both `PUT` and `DELETE` are idempotent in effect, so a repeated `DELETE` may return `404` after the first succeeds. [HTTP method semantics](https://www.rfc-editor.org/rfc/rfc9110.html#name-methods)
- `PATCH` applies a JSON Merge Patch atomically with `Content-Type: application/merge-patch+json`. Accept an object for object resources. Omitted members are preserved, `null` removes a member, and arrays are replaced as a whole. Validate the resulting resource before saving. [RFC 5789](https://www.rfc-editor.org/rfc/rfc5789.html) · [RFC 7396](https://www.rfc-editor.org/rfc/rfc7396.html)
- For resources that use optimistic concurrency, return a strong `ETag` on reads and require that specific tag in `If-Match` on updates and deletes. Check the tag atomically with the write. Return `428` when it is missing and `412` when it is stale. [Conditional requests](https://www.rfc-editor.org/rfc/rfc9110.html#name-if-match)
- Treat `POST` and `PATCH` as unsafe to retry automatically unless their contract explicitly guarantees retry safety. When a contract supports `Idempotency-Key`, send a client-generated unique value as a Structured Field string. Reuse it only for a retry of the same logical request. Scope it to the caller, method, and target URI. A matching completed request replays the recorded status, body, and relevant headers after access checks. Return `409` for a matching request still in progress, or `422` if the key is reused with different input. If the contract requires a key, return `400` when it is absent. Document the retention window and persist the record in PostgreSQL with transactional deduplication of local side effects. [IETF Idempotency-Key Internet-Draft](https://datatracker.ietf.org/doc/html/draft-ietf-httpapi-idempotency-key-header-09)
