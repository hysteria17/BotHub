# BotHub development plan

## First usable release

A visitor can find a published bot, register or sign in, choose an available model, and have a conversation with the bot. The signed-in user can reopen the conversation and see the remaining Bottie balance. One synthetic published bot and one locally configured Ollama model are enough to demonstrate this flow. Registration provides 150 Botties for the first requests.

The first technical milestone is an administrator adding a local Ollama model after confirming it can generate a response (slices 1–3). Basic chat is available after slice 6. The first release with Bottie charging is ready after slice 7. Plan the remaining workflows in the [draft MVP specification](product-specification.md) after the first release is ready.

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

### 3. Add a model and test its connection

**Story.** As an administrator, I can enter a model's settings, test that it responds, and save the model for future chats.

**Acceptance criteria**

- The Models tab has an Add Model form with the API base URL, API token, model identifier, and request cost in Botties. The token field is masked.
- Before saving, the administrator can click **Test connection**. The backend uses the current form settings to send a short fixed prompt to the specified model. The form reports success when the model returns a valid generated reply, and shows a sanitized error on failure or a timeout at 60 seconds.
- The test leaves model records and Bottie balances unchanged. The administrator can correct the form and try again. Saving is a separate action that persists the model in PostgreSQL, with a case-insensitively unique identifier and a non-negative whole-Bottie cost.
- The server restricts testing and saving to administrators. The slice is verified by testing and saving a local Ollama model through the form.

**Depends on** slice 1 and local Ollama. This slice introduces `models` and the provider client that chat will reuse.

### 4. Create and manage bots

**Stories.** As a creator, I can create, view, edit, publish, and delete my bots. As an administrator, I can also manage bots created by other users.

**Acceptance criteria**

- From the bot management screen, the administrator can add a bot, find it in the list, open its details, edit it, and delete it. Changes persist in PostgreSQL and are reflected after reloading the screen.
- The form has fields for the name, description, meta-prompt, type, and optional greeting message. A bot can be saved with or without a greeting. An existing greeting can be edited or cleared. The API enforces the specified field lengths and case-insensitive name uniqueness. The form offers `Entertainment` and `Professional`.
- A new bot starts unpublished. An authorized edit can publish it by updating its publication status.
- A regular fixture account can use the same screen to create and manage its own bots. The API denies management access to other users. An administrative edit preserves ownership.

**Depends on** slice 1 for sign-in and permissions. This slice introduces `bots`. Its deliverable is the bot management UI, API, and persistence.

### 5. Browse and search the public bot catalog

**Story.** As a visitor, I can find a published character from the home page and read its details before starting a chat in a later release slice.

**Acceptance criteria**

- The home page (`/`) lists published bots and is available without signing in. Visitors can open any listed bot's detail page.
- A single query matches a case-insensitive substring in either the bot name or its description using PostgreSQL `ILIKE`. An empty query shows the published catalog. Unpublished bots are excluded even when they match, and the UI shows an empty state when a search has no results.
- The detail page shows the bot's name, the creator's current `username` as the author, and the description. Reopening the page after the creator changes their username shows the updated author. The login email stays private.
- **Start chat** is enabled and can be clicked. Clicking it leaves the visitor on the same page without sending a request. Its chat action is delivered in slice 6.

**Depends on** slices 2 and 4 for editable author usernames and published bots.

### 6. Start and continue a basic chat

**Story.** As a signed-in user, I can open a chat with a published character, choose an active model, send messages, and return to my saved conversation.

**Acceptance criteria**

- **Start chat** opens the selected bot's chat page. For a new chat, the user selects a model from the active list. The API validates the selection and saves it with the conversation on the first submitted message. PostgreSQL enforces one current conversation per user and bot, including when first messages arrive concurrently.
- On each send, the server uses the bot's current meta-prompt as the system prompt, followed by the conversation history in order and the new user message. The server calls the selected LLM and returns the complete reply in a single HTTP response. The browser displays it after the request completes.
- PostgreSQL stores user messages and successful assistant replies, including the model name used for each reply. Reopening the chat restores the ordered history and the selected model. The API limits access to the conversation and messages to their owner.
- A provider error or a timeout after 60 seconds leaves the submitted user message in history. The UI shows a sanitized error, and no assistant reply or error entry is added to history.
- Hard-deleting a bot also removes its conversations and messages.

**Depends on** slices 2, 3, and 5 for the regular user session, provider client and model list, and bot detail page. This slice introduces `conversations` and `messages`. Verify with active local models configured at zero cost until slice 7 adds charging.

### 7. Spend Botties on successful replies

**Story.** As a signed-in user, I can see my balance and pay the configured cost when I receive a model reply.

**Acceptance criteria**

- The model selector shows the configured request cost. A successful reply deducts that cost once. The displayed balance reflects the deduction. A zero-cost model leaves the balance intact.
- Insufficient funds are rejected before a model call. Failed and timed-out calls leave the balance intact. Concurrent requests preserve a non-negative balance.

**Depends on** slice 6.

**Release check.** On a fresh local database, the administrator tests and saves a local model with a positive request cost, then creates and publishes a sample bot. A visitor can find the bot through home-page search, open its details, register, sign in, click **Start chat**, select the model, send a message, see the charged balance, reopen the chat with its history intact, and sign out.

## Implementation order and open decisions

- Deliver **1 → 2 → 3 → 4 → 5** for administrator sign-in, regular user accounts, model setup, bot management, and the public catalog. Implement basic chat in **6**, then add charging in **7**.
- The first administrator is created by the initial Flyway migration. Define the environment variable names and how the migration receives the bootstrap values in slice 1. Choose a local model for slice 3 and create a sample bot through the management interface in slice 4.
- Define chat concurrency, retry behavior, and endpoint contracts during implementation. Verify the documented deletion cascades as dependent tables are added.
- Track the specification's educational exercises separately from this delivery sequence. Resolve any open access rules in the affected product and endpoint specifications.
