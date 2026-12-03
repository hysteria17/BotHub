# BotHub development plan

## First usable release

A visitor can find a published bot, register or sign in, choose an available model, and have a conversation with the bot. The signed-in user can reopen the conversation and see the remaining Bottie balance. One synthetic published bot and one locally configured Ollama model are enough to demonstrate this flow. Registration provides 150 Botties for the first requests.

The first technical milestone is an administrator testing and managing local Ollama models (slices 1–3). Basic chat is available after slice 6. The first release with Bottie charging is ready after slice 7. Slice 8 follows with simulated Bottie purchases, and slice 9 adds password reset for local testing. The [draft MVP specification](product-specification.md) describes the remaining workflows.

Each slice delivers its PostgreSQL changes, server behavior and authorization, API contract, and React workflow together. Add Flyway migrations as the relevant entities enter the product. Use the [architecture](architecture.md), [domain model](entity-domain-model.md), and [API conventions](api-conventions.md) for implementation and document each endpoint contract in its slice. Use the [local setup](../README.md#local-infrastructure) and synthetic test data throughout.

The React and Spring Boot scaffolds are in place before slice 1. See the [local run instructions](../README.md#run-the-application) and [development checks](../README.md#development-checks).

## Release 1 · Browse and chat

### 1. Sign in as the initial administrator

**Status — Completed.**

**Story.** As an administrator, I can sign in using the account created during local database setup.

**API contract.** [OpenAPI YAML](openapi.yaml) defines CSRF token retrieval, sign-in, and current account lookup for the protected page.

**Acceptance criteria**

- On a fresh local PostgreSQL database, the initial Flyway migration creates `users` and automatically inserts one active account with `is_admin = true` and a randomly generated `username`. Restarting the application preserves the account and its username. Local bootstrap credentials come from environment variables and stay out of source control.
- The administrator can enter those credentials in the sign-in form and reach a minimal protected page. The server recognizes the administrator role from the persisted account on subsequent requests.
- Invalid credentials produce a sign-in error. The API rejects protected requests without a valid session.

**Depends on** local PostgreSQL and the React and Spring Boot scaffolds.

### 2. Register, sign in, and sign out

**Status — Completed.**

**Stories.** As a visitor, I can create a regular account, sign in with my email and password, and sign out when I am done. As a signed-in user, I can change my public username.

**API contract.** [OpenAPI YAML](openapi.yaml) defines registration, sign-out, and username editing, and extends sign-in and current-account lookup with the Bottie balance.

**Implementation plan.** [Slice 2 implementation plan](slice-2-implementation-plan.md).

**Acceptance criteria**

- The registration form accepts a valid email and matching passwords. The API rejects case-insensitive duplicate emails and creates a regular account with a randomly generated `username`, 150 Botties, and a recorded reward timestamp.
- After registration, the user can sign in through the form from slice 1 and reach a protected page available to regular users. A successful sign-in credits 50 Botties once at least 24 hours have elapsed since the previous reward. A blocked fixture account cannot sign in or perform authenticated operations.
- A signed-in user can edit their own username from the account page. The change persists across sign-ins. The API rejects blank usernames and attempts to change another user's username. Different accounts can use the same username, and sign-in continues to use email and password.
- **Sign out** calls `POST /api/v1/auth/logout` to end the current server-side session and clear its browser cookie. The UI returns the user to the sign-in page. A protected API request using the ended session returns `401`, and the user can sign in again.

**Depends on** slice 1 for the `users` table and shared sign-in flow.

### 3. Manage models and test connections

**Status — Completed.**

**Story.** As an administrator, I can add, list, view, edit, and delete models for future chats. I can test a model's connection before saving its settings.

**API contract.** The [OpenAPI YAML](openapi.yaml) defines model creation and listing at `/api/v1/models`, viewing, updating, and deleting at `/api/v1/models/{modelId}`, and connection testing at `/api/v1/models/test-connection`.

**Implementation plan.** [Slice 3 implementation plan](slice-3-implementation-plan.md).

**Acceptance criteria**

- The Models tab lists saved models with pagination. The administrator can add a model, open its details, edit it, and confirm its deletion. The list and details reflect committed changes after reload.
- The forms expose the API base URL, model identifier, request cost in Botties, optional provider name and description, and a masked API token input. Editing lets the administrator keep, replace, or clear the stored token. The token value stays out of API responses. Local Ollama can use an empty token.
- **Test connection** sends a short fixed prompt using the URL, identifier, and explicit token value from the current form. The form reports a valid generated reply as success, shows a sanitized provider failure, and reports a timeout at 60 seconds. Testing leaves model records and Bottie balances unchanged.
- Creating and updating persist settings in PostgreSQL independently of testing. The API enforces a case-insensitively unique identifier and a non-negative whole-Bottie cost. Deletion permanently removes the model row and its stored token. The model disappears from the list, and requests for its old ID return `404`. Adding a model with the same identifier creates a record with a new ID.
- The server restricts all model operations to active administrators and requires CSRF protection on writes and connection tests. Verify the full workflow with a local Ollama model.
- The backend logs model operations using the existing structured logs and request ID correlation. The logs cover reads, successful writes, connection test outcomes, and rejected or failed requests. Sensitive values stay out of the logs.

**Depends on** slice 1 and local Ollama. This slice introduces `models` and the provider client that chat will reuse. Slice 6 adds the foreign keys that clear model references on deletion.

### 4. Create and manage bots

**Status — Completed.**

**Stories.** As a signed-in user, I can create bots and list, view, edit, publish, and delete the bots I create. As an administrator, I can create bots and list, view, edit, publish, and delete any bot.

**API contract.** The [OpenAPI YAML](openapi.yaml) defines managed bot listing and creation at `/api/v1/bots` and detail, editing, publication changes, and deletion at `/api/v1/bots/{botId}`.

**Implementation plan.** [Slice 4 implementation plan](slice-4-implementation-plan.md).

**Acceptance criteria**

- Active regular users and administrators use the same bot management screen to create bots, list them, open their details, edit them, and delete them. Each new bot belongs to the signed-in account that creates it. Changes persist in PostgreSQL and appear after reloading the screen.
- The form has fields for the name, description, meta-prompt, type, and optional greeting message. A bot can be saved with or without a greeting. An existing greeting can be edited or cleared. The API enforces the specified field lengths and case-insensitive name uniqueness. The form offers `Entertainment` and `Professional`.
- A new bot starts unpublished. An authorized edit can publish it by updating its publication status.
- The management list includes only the signed-in user's own bots for a regular account and all bots for an administrator, regardless of publication status. The API also enforces this ownership rule for management detail requests, edits, publication changes, and deletions by ID. Verify that a regular user cannot perform these operations on another user's bot and that an administrator can. An administrative edit preserves ownership.

**Depends on** slices 1 and 2 for administrator and regular user accounts and the shared sign-in flow. This slice introduces `bots`. Its deliverable is the bot management UI, API, and persistence.

### 5. Browse and search the public bot catalog

**Status — Completed.**

**Story.** As a visitor, I can find a published character from the home page and read its details before starting a chat in a later release slice.

**API contract.** The [OpenAPI specification](openapi.yaml) defines public reads at `GET /api/v1/catalog/bots` and `GET /api/v1/catalog/bots/{botId}`.

**Implementation plan.** [Slice 5 implementation plan](slice-5-implementation-plan.md) · [Frontend follow-up](slice-5-frontend-follow-up.md).

**Redis cache.** Cache only the public catalog's first page with default sorting and no search. The proposed defaults are page `0`, page size `25`, ID ascending, and a 60-second time to live. Treat a blank search as no search. Cache the public card data and pagination metadata, including an empty first page. Serve non-empty searches, later pages, other page sizes, alternative sort orders, and bot details directly from PostgreSQL.

**Acceptance criteria**

- The home page (`/`) lists published bots and is available without signing in. Visitors can open any listed bot's detail page.
- A single query matches a case-insensitive substring in either the bot name or its description using PostgreSQL `ILIKE`. An empty query shows the published catalog. Unpublished bots are excluded even when they match, and the UI shows an empty state when a search has no results.
- The first eligible read fills the Redis cache from PostgreSQL, and a repeat read before expiry uses the cached page. Verify that searches and requests with different pagination or sorting bypass Redis and that the next eligible read after expiry reloads the page.
- Publishing, unpublishing, deleting a published bot, or editing data shown on its public card invalidates the cached page after the database transaction commits. A rolled-back write leaves the cache intact. Verify that subsequent reads reflect the committed change, including when a cache fill overlaps the write.
- PostgreSQL serves the default catalog page when Redis is unavailable. If an invalidation fails, keep serving from PostgreSQL until the stale entry has been cleared or has expired.
- The detail page shows the bot's name, the creator's current `username` as the author, and the description. Reopening the page after the creator changes their username shows the updated author. The login email stays private.
- **Start chat** is enabled and can be clicked. Clicking it leaves the visitor on the same page without sending a request. Its chat action is delivered in slice 6.

**Depends on** slices 2 and 4 for editable author usernames and published bots.

### 6. Start and continue a basic chat

**Status — Completed.**

**Story.** As a signed-in user, I can open a chat with a published character, choose an available model, send messages, and return to my saved conversation.

**API contract.** [OpenAPI YAML](openapi.yaml) defines model selection at `GET /api/v1/chat-models`, conversation and history retrieval at `GET /api/v1/bots/{botId}/conversations/current`, and synchronous message submission at `POST /api/v1/bots/{botId}/conversations/current/messages`. It covers saved model selection, overlapping sends, and recovery after a provider failure.

**Implementation plan.** [Slice 6 implementation plan](slice-6-implementation-plan.md) · [Frontend follow-up](slice-6-frontend-follow-up.md).

**Scope decisions.** Slice 6 follows the published-bot story. The draft MVP's unpublished direct-access exercise and user-initiated history deletion remain outside this slice. Charging and cost display are specified in slice 7.

**Acceptance criteria**

- **Start chat** opens the selected bot's chat page. For a new chat, the user selects an available model. The API validates the selection and saves it with the conversation on the first submitted message. PostgreSQL enforces one current conversation per user and bot, including when first messages arrive concurrently.
- On each send, the server uses the bot's current meta-prompt as the system prompt, followed by the conversation history in order and the new user message. The server calls the selected LLM and returns the complete reply in a single HTTP response. The browser displays it after the request completes.
- PostgreSQL stores user messages and successful assistant replies, including the model name used for each reply. Reopening the chat restores the ordered history and the selected model. The API limits access to the conversation and messages to their owner.
- A provider error or a timeout after 60 seconds leaves the submitted user message in history. The UI shows a sanitized error, and no assistant reply or error entry is added to history.
- Hard-deleting a bot also removes its conversations and messages.
- Deleting a model clears its references in conversations and messages via `ON DELETE SET NULL`. Chat history and recorded model names remain visible. Affected conversations require a model selection before the next message, even if an administrator has added a model with the same name again.

**Depends on** slices 2, 3, and 5 for the regular user session, provider client and model list, and bot detail page. This slice introduces `conversations` and `messages`. Verify with local models configured at zero cost until slice 7 adds charging.

### 7. Spend Botties on successful replies

**Status — Completed.**

**Story.** As a signed-in user, I can see my balance and pay the configured cost when I receive a model reply.

**API contract.** [OpenAPI YAML](openapi.yaml) adds `requestCostBotties` to the chat model selector and `chargedBotties` and `bottiesBalance` to a successful message response. The send returns `409 insufficient_botties` when the caller cannot cover the cost. The chat can read the committed balance from the existing `GET /api/v1/users/me` endpoint.

**Implementation plan.** [Slice 7 implementation plan](slice-7-implementation-plan.md).

**Acceptance criteria**

- The model selector shows the configured request cost. A successful reply deducts that cost once. The displayed balance reflects the deduction. A zero-cost model leaves the balance intact.
- Insufficient funds are rejected before a model call. Failed and timed-out calls leave the balance intact. Concurrent requests preserve a non-negative balance.

**Depends on** slice 6.

**Release check.** On a fresh local database, the administrator tests and saves a local model with a positive request cost, then creates and publishes a sample bot. A visitor can find the bot through home-page search, open its details, register, sign in, click **Start chat**, select the model, send a message, see the charged balance, reopen the chat with its history intact, and sign out.

## Post-release · Buy Botties

### 8. Manage test cards and buy Bottie packages

**Status — Completed.**

**Story.** As a signed-in user, I can add, view, edit, and delete my test cards in the **Payment methods** tab on the **Account** page. I can select any of my saved cards to buy a Bottie package in a simulated checkout.

**API contract.** The [OpenAPI YAML](openapi.yaml) defines card creation and listing at `/api/v1/payment-cards`, card detail, editing, and deletion at `/api/v1/payment-cards/{paymentCardId}`, package listing at `/api/v1/bottie-packages`, and purchase confirmation at `/api/v1/bottie-purchases`.

**Implementation plan.** [Slice 8 implementation plan](slice-8-implementation-plan.md).

**Acceptance criteria**

- The **Account** page has a dedicated **Payment methods** tab where an active user can list their saved cards, open a card's details, and add multiple cards. The list shows each card's display name and masked number. The detail view also shows the expiration month and year. An empty list offers **Add card**.
- The add and edit forms accept a display name, card number, expiration month and year, and CVC. The edit form pre-fills the display name and expiration and lets the user keep or replace the saved number and CVC. BotHub accepts synthetic card values as text without card-format validation and persists them in PostgreSQL under the signed-in account. Full card numbers and CVCs stay out of API responses and logs.
- A user can permanently delete a saved card after confirming. Additions and edits appear in the card list and checkout selector after saving and persist across reloads. A deleted card disappears from both views, and later requests for its ID return `404`.
- Checkout offers 200 Botties for USD 5, 500 for USD 10, and 1,000 for USD 20, as defined in the [product specification](product-specification.md#9-botties-and-payments). The user selects a package and one of their saved cards, then confirms the simulated purchase. If the user has no saved cards, checkout prompts them to add one. Use only synthetic test card data in the local app. The purchase runs entirely inside BotHub.
- The server requires an active session for card and purchase operations and CSRF protection for writes. The card list is scoped to the signed-in account, and viewing, editing, or deleting a card owned by another account returns `404`, including for administrators. The server credits the configured package amount only after verifying the package and that the selected card belongs to the caller. An unknown package or a missing, deleted, or other account's card leaves the balance unchanged.
- Each successful purchase increments the balance in one PostgreSQL transaction using the same account row lock as chat charges and sign-in rewards. The response returns the committed balance, and the account page refreshes its display. Checkout disables repeat submission while the request is pending and refreshes the balance after an interrupted request before the user can confirm again.

**Depends on** slices 2 and 7 for signed-in accounts and balance handling. This slice introduces `payment_cards` using the [domain model](entity-domain-model.md#payment-cards).

## Post-release · Account recovery

### 9. Reset a forgotten password

**Status — Completed.**

**Story.** As a user who has forgotten my password, I can request a reset from **Sign in** and set a new password using a link from the local backend console.

**API contract.** The [OpenAPI YAML](openapi.yaml) defines `POST /api/v1/auth/password-reset/request` and `POST /api/v1/auth/password-reset/confirm`. Both endpoints are available without signing in and follow the existing CSRF conventions.

**Implementation plan.** [Slice 9 implementation plan](slice-9-implementation-plan.md).

**Acceptance criteria**

- **Reset password** on the **Sign in** form opens a form with an **Email** field and a **Reset** button. The request endpoint returns the same `202 Accepted` response for a valid email address whether the account is active, blocked, or unknown. The response and browser UI contain only a generic acknowledgment.
- The backend prints a reset link for an active synthetic account in the local backend terminal when `BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED=true`. The setting defaults to off. The console is accessible only to the local developer, and reset links stay out of collected logs. This workflow requires no mail server or email provider.
- The link opens the React page at `/reset-password#token=<JWT>`. The signed JWT includes the account ID as `sub`, the account email, the `password_reset` purpose, a unique `jti`, and an expiration (`exp`). Use 15 minutes as the initial lifetime.
- On page load, React reads the JWT from the URL fragment, puts it in a hidden `token` input, and displays **New password** and **Confirm password**. If the token is missing, React displays an invalid-link message. On submission, React sends the hidden input value with the new password and its confirmation in the JSON request.
- The confirm endpoint verifies the JWT signature, purpose, expiration, email, and keyed password-state claim. It loads the active account by the verified `sub` and checks the current password state under the existing account row lock. Apply the existing password rules and `PasswordEncoder`. Committing the new hash invalidates all reset links issued for the preceding hash.
- After a successful reset, return the user to **Sign in**. Existing sessions stay active. Verify that the new password works, the old password fails, and invalid, expired, or superseded links cannot change the password.

**Depends on** slices 1 and 2 for persisted accounts, password handling, and the shared sign-in flow.

## Implementation order and open decisions

- Deliver **1 → 2 → 3 → 4 → 5** for administrator sign-in, regular user accounts, model setup, bot management, and the public catalog. Implement basic chat in **6**, then add charging in **7**, saved card management and simulated purchases in **8**, and local password reset in **9**.
- The first administrator is created by the initial Flyway migration. Define the environment variable names and how the migration receives the bootstrap values in slice 1. Choose a local model for slice 3 and create a sample bot through the management interface in slice 4.
- Track the specification's educational exercises separately from this delivery sequence. Resolve any open access rules in the affected product and endpoint specifications.
