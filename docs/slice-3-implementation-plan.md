# Slice 3 implementation plan for model management

> **Completed.** All work described in this implementation plan is complete. Do not
> refer to this file for implementation work.

An active administrator uses the Models tab to add, list, view, edit, and permanently delete model configurations. The administrator can test the current connection settings against local Ollama before saving. The backend records model operation outcomes through the existing logging mechanism. [Release plan](plan.md#3-manage-models-and-test-connections) · [OpenAPI contract](openapi.yaml)

## 1. Add model persistence

1. Add `backend/src/main/resources/db/migration/V2__create_models.sql`. Create `models` with a `BIGINT` identity key, a unique index on `LOWER(name)`, nullable `provider_name` and `description`, required `api_base_url` and `api_token`, and a non-negative `INTEGER` request cost. Store `''` for local Ollama when it requires no credential. Map the table with JPA and keep Hibernate schema validation enabled. [Models domain model](entity-domain-model.md#models)
2. Create and update models in transactions. Preserve the provider identifier as submitted and use the database index as the authority for case-insensitive uniqueness. Translate violations of that index to `409 model_name_already_exists`, including concurrent writes. Allow a case-only rename of the same model. [OpenAPI contract](openapi.yaml)
3. Query saved rows for the collection and detail views. Sort before paginating and fetch one extra row to compute `hasNext`. Keep stored tokens out of response DTOs and expose `hasApiToken` as a boolean. Use a numeric offset calculation that handles the full documented page range and returns an empty result beyond the end. [OpenAPI contract](openapi.yaml)
4. Serialize updates and deletion on the same model row. Apply patches to the latest committed row, preserve omitted fields, and validate the result before writing. Delete the row in a transaction and release its name for reuse when the transaction commits. Requests for the old ID return `404`. In slice 6, define both model foreign keys with `ON DELETE SET NULL` so PostgreSQL clears the references in the deletion transaction while preserving conversations, messages, and `messages.model_name`. [Models domain model](entity-domain-model.md#models)

## 2. Implement the provider client and administrator API

1. Add the model feature with separate application, API, persistence, and provider integration code. Reuse the existing HTTP and JSON dependencies. Give the application a provider client that accepts connection settings and messages so chat can reuse it in slice 6. Keep the fixed test prompt in the connection-test use case.
2. Send a single non-streaming request to `{apiBaseUrl}/chat/completions`, preserving the configured base path and using one slash at the join. Use the submitted identifier as `model` and the OpenAPI contract's fixed user prompt. Send the bearer header only for a non-empty token. Disable provider redirects and automatic retries. Apply one 60-second deadline from before connection setup through receipt of the complete response. A successful response is `2xx` with a first-choice assistant message containing non-blank text. Return sanitized `502` or `504` Problem Details on failure or timeout. [OpenAPI contract](openapi.yaml)
3. Require an active administrator for reads, writes, and connection tests. Resolve the session and read the persisted account's blocked and administrator flags. For `POST`, `PATCH`, and `DELETE`, perform those checks before CSRF validation. Reject unauthorized requests before model lookup, body processing, or a provider call. Reuse the session challenge, JSON Problem Details, and `Cache-Control: no-store`. Validate model IDs, query parameters, content types, and request bodies against the contract, including field pointers for `422`. [Authentication architecture](architecture.md#authentication-and-authorization) · [OpenAPI contract](openapi.yaml)

| Operation | Implementation |
| --- | --- |
| `POST /api/v1/models/test-connection` | Test the URL, token, and identifier from the submitted form. Return `200` with `connected: true` on success. Leave model records and Bottie balances unchanged for every outcome. |
| `POST /api/v1/models` | Validate the connection settings, whole-Bottie cost, and optional metadata. Create a model and return `201` with `Location` and the token-free model response. |
| `GET /api/v1/models` | Return a paginated list of saved models. Support sorting by ID, name, and cost. Default to ascending ID and use ascending ID as the tie-breaker when omitted. |
| `GET /api/v1/models/{modelId}` | Return the current settings for a saved model. Return `404 model_not_found` if the ID has no matching row. |
| `PATCH /api/v1/models/{modelId}` | Apply JSON Merge Patch and return `200` with the updated model. Preserve omitted fields, clear optional metadata with `null`, and clear the token with `""`. An explicit `null` for a required stored value fails validation. |
| `DELETE /api/v1/models/{modelId}` | Permanently delete the model configuration and return `204` with no body. Later detail, update, and delete requests for the same ID return `404`. |

CRUD requests leave Bottie balances unchanged and make no provider calls. Creating and updating have no prerequisite connection test. [OpenAPI contract](openapi.yaml)

## 3. Build the React Models tab

1. Add **Models** under the existing protected `/admin` view. Reuse session restoration, access-denied behavior, the CSRF flow, and relative `/api/v1` URLs. Load the model list with previous and next page controls. Open an entry through the detail endpoint and handle loading, empty, unavailable, and deleted states.
2. Reuse the add and edit form for the API base URL, model identifier, request cost, optional provider name and description, and masked token input. On create, send the required fields and any supplied metadata. On edit, send changed fields only. Default to keeping the stored token by omitting `apiToken`. Give the administrator explicit actions to replace it or clear it. Use `hasApiToken` to show whether a token is stored. Keep entered tokens in form memory and clear them after a successful save or when the form is left.
3. Send the current URL, identifier, and explicit token value for **Test connection**. Use an empty token for a model with no credential. In edit mode, testing with a stored non-empty token requires entering a token or explicitly clearing it in the form first. Show pending, success, provider failure, or timeout feedback. Clear the previous result when connection settings change.
4. Confirm that deletion permanently removes the saved configuration before sending the request. Reload the current list after committed writes and return to the preceding page if deletion empties the last page. Show the saved details after creation or update. Use the API's field errors and duplicate-name message and preserve unsaved input for correction. Prevent duplicate submissions while a test or write is pending. For `csrf_failed`, obtain a fresh token before an explicit user retry. Handle `401` and `access_denied` through the existing protected-page behavior.

## 4. Record significant events

This section records the original slice design. See the [security filter refactor plan](security-filter-refactor-plan.md#3-remove-manual-route-matching-and-simplify-logging) for the current split between HTTP logging and model events.

Reuse `ApiRequestLoggingFilter`, SLF4J structured key-value fields, and the existing console configuration. Use the static model routes and the `/api/v1/models/{modelId}` route template for requests rejected before handler mapping, keeping raw path values out of the logs. Keep the existing `http_request` event for method, route, status, and `durationMs`. Use the existing `requestId` in MDC to correlate it and each model event with the server-generated `X-Request-ID` response header. Preserve correlation if provider work crosses a thread boundary. Both the default text output and the existing Logstash JSON format must include the event fields. [Logging architecture](architecture.md#logging) · [Console formats](../README.md#backend-logs)

Emit one model outcome event for each supported request. Use static messages, a stable `event` name and `outcome`, and a stable `reason` on failure. Include `accountId` when the session resolves to an account and `modelId` when a model row is identified. Emit `model_created`, `model_updated`, and `model_deleted` only after the corresponding transaction commits, using the account event pattern. A valid empty patch is logged as a successful update.

| Outcome | Event and fields |
| --- | --- |
| Connection test succeeded | `model_connection_test_succeeded`, `outcome=success` |
| Connection test failed or timed out | `model_connection_test_failed`, `outcome=failure`, `reason=model_provider_error`, `model_provider_timeout`, or `internal_error` |
| Model list or detail returned | `model_listed` or `model_viewed`, `outcome=success` |
| Model created, updated, or deleted | `model_created`, `model_updated`, or `model_deleted`, `outcome=success` |
| Model read or write failed | `model_list_failed`, `model_view_failed`, `model_create_failed`, `model_update_failed`, or `model_delete_failed`, `outcome=failure`, `reason` set to the applicable Problem Details code |
| Request rejected before an operation runs | `model_request_rejected`, `outcome=failure`, `reason` set to the Problem Details code for authentication, access, CSRF, malformed input, media type, or validation failure |

Omit model settings, API tokens, session and CSRF data, request and provider bodies, query strings, and raw exception details from logs. Update the README and architecture logging sections when implementing these events. [Logging architecture](architecture.md#logging)

## 5. Verify the slice

- **Application and provider tests.** Use a stubbed transport and controllable deadline. Assert path joining, the exact model and fixed prompt, bearer header handling, response validation, error mapping, and timeout behavior. Confirm that testing leaves models and balances unchanged and that CRUD makes no provider calls.
- **HTTP and logging tests.** Use in-process MockMvc for all six operations. Cover active administrator checks, session and CSRF precedence, invalid IDs and queries, page defaults and sorting, empty pages, token-free responses, merge patch omission and clearing, duplicates, and sanitized provider errors. Assert `Location` resolves to the created detail, deletion returns an empty `204`, and a deleted model is absent from the list and returns `404` on detail, patch, and delete. Capture correlated outcomes including pre-controller rejections and prove that rolled-back writes emit no success event and sensitive synthetic values stay out of text and Logstash JSON logs. [OpenAPI contract](openapi.yaml)
- **PostgreSQL tests.** Apply V2 in scratch schemas on the existing instance. Verify token and metadata persistence, zero-cost and negative-cost behavior, case-only rename, and concurrent create or update conflicts. Exercise concurrent patches to distinct fields and an update racing deletion. Verify physical row removal and create a new model with a case variant of the deleted name to verify name reuse and allocation of a new ID. [PostgreSQL test setup](../README.md#run-the-postgresql-integration-tests)
- **React tests.** Use Vitest to check administrator access, listing and pagination, details, token masking, keep/replace/clear payloads, stale test feedback after edits, and deletion confirmation and refresh. Cover success and error states, including CSRF recovery and duplicate-submit prevention.
- **Local Ollama check.** Exercise the rendered Models tab programmatically against the existing backend and local Ollama, with the existing PostgreSQL instance in an isolated schema. Sign in as the fixture administrator, test an installed model with an empty token, add it, find and open it, edit its cost, and delete it. Verify the refreshed views, physical row removal, the unchanged Bottie balance, and the correlated logs. Record the model tag used. [Local setup](../README.md#run-the-application)
- **Repository checks.** Run `mvn verify` from `backend/` and `npm run lint`, `npm run format:check`, `npm test`, and `npm run build` from `frontend/`. Record the results and identify any service-dependent checks that could not run. [Development checks](../README.md#development-checks)
