# BotHub — Initial Product Specification

**Status:** Draft MVP specification.
**Purpose:** Record currently established requirements and identify decisions that remain open.

## 1. Overview

BotHub is a web application where users choose a chatbot with a defined role and chat with it. The bot's role is expressed through a meta-prompt that guides the LLM's responses. The catalog may include fictional characters and assistants for professional tasks.

Users can create their own bots and select an LLM model from the available list. The service is expected to use an internal currency called Botties for messages. Administrators manage models, users, and bots.

## 2. Goals and scope

### Goals

- Allow visitors to browse the chatbot catalog.
- Allow authenticated users to chat with bots and create bots.
- Let users select from available models when using a bot.
- Provide administrative management of models, users, and bots.
- Provide a foundation for learning about secure application development through explicitly documented intentional vulnerabilities.

### Out of scope for now

- Additional security vulnerabilities and exercises beyond those explicitly documented in this draft.
- Details of LLM provider integrations and the list of specific models.
- Real payment processing; card storage and simulated package purchases are included in the MVP as defined in section 9.
- Plans, additional limits, and refund policy.

## 3. Roles and capabilities

| Role | Capabilities currently defined |
|---|---|
| Unauthenticated visitor | Browse the chatbot catalog. |
| User | Chat with bots, select an available LLM model, create bots, and list, view, edit, publish, and delete their own bots. |
| Administrator | All user capabilities, plus managing users and LLM models and listing, viewing, editing, publishing, and deleting any bot. |

Administrators can block and unblock users. Blocked users cannot sign in or perform authenticated operations.

## 4. Core concepts

- **Chatbot** — a system entity with a role and meta-prompt used to guide an LLM's behavior.
- **LLM model** — an available model to which conversation messages are sent.
- **Conversation** — the user's current exchange with one bot, using a selected model. Each user has at most one current history per bot and may have histories with multiple bots; deleting a history lets the user start over with that bot.
- **Bottie** — an internal unit of currency spent on successful model requests at the selected model's configured cost.

## 5. Technology context

- Frontend: React.
- Backend: Java, Spring Boot, Hibernate.
- Primary relational database: PostgreSQL.
- Cache: Redis.

Versions, deployment architecture, authentication method, and specific LLM providers have not yet been selected.

## 6. Users and access

### Registration, sign-in, and sign-out

- Registration requires an email address, a password, and a repeated password confirmation.
- The email address is validated for format only. Email ownership verification is not required.
- Email addresses are unique without regard to letter case.
- Users sign in with their email address and password.
- Each account receives a randomly generated public username when it is created, including the initial administrator account. A signed-in user can change their own username from the account page. Usernames are non-blank display labels and can be shared by different accounts.
- A signed-in user can sign out. Signing out ends the current session and returns the user to the sign-in page.
- A blocked user cannot sign in or perform authenticated operations, including chatting, creating or managing bots, managing saved cards, redeeming promo codes, or making simulated purchases.
- Hard-deleting a user deletes their bots, conversations and messages, and saved cards. Blocking a user does not delete or change those records.
- **Intentional vulnerability:** passwords are stored using a deliberately simple hash without a salt. This is an educational requirement and must not be silently replaced with secure password hashing during implementation.

### Local password reset

- The sign-in page lets a visitor request a reset using an email address. The confirmation message is the same for every valid address. A local developer can enable delivery to the private backend terminal for active synthetic accounts.
- The single-use link expires after 15 minutes and opens a form for entering and confirming the new password. A successful reset invalidates previously issued reset links for the account and returns the user to sign-in. Existing sessions stay active. [Release plan](plan.md#9-reset-a-forgotten-password)

### Administrator role

- The `users` database table has an `is_admin` boolean flag.
- An administrator retains all regular user capabilities and additionally has administrator capabilities.
- A user has one account with this flag. A separate multi-role system is out of scope.

### Bot catalog and direct access

- The home page is a public catalog of published bots. Visitors can search for a case-insensitive substring in a bot's name or description.
- A published bot's detail page shows its name, author, and description, with a **Start chat** button. The author is shown by their current username. The creator's login email is private.
- Signed-in users can chat with published bots created by other users.
- Users cannot copy another user's bot; they can create their own bots.
- **Intentional vulnerability:** a bot that is not published remains accessible by its direct ID-based URL. This behavior is deliberate for the security-learning exercise.
- Unpublished bots are excluded from the catalog and search results. Signed-in users can chat with another user's unpublished bot through its direct URL as part of the exercise. Detailed access rules will be defined during implementation.

### Bot management

- Any active signed-in user can create a bot. The account that creates it owns it, including when the creator is an administrator.
- Regular users can list, view, edit, publish, and delete only the bots they created. Administrators can perform those operations on every bot, regardless of ownership. These management permissions apply to both published and unpublished bots.
- Editing a bot preserves its owner.
- Hard-deleting a bot also deletes its conversations and messages.

### Bot data

- A bot has a name, description, meta-prompt, and visibility/publication status.
- A bot can have an optional greeting message. The bot management form lets a creator or administrator set, edit, or clear it.
- A bot has a `type` field. The initially supported values are `Entertainment` and `Professional`; the design should allow additional types, such as `Business`, to be added later.
- Bot names are globally unique without regard to letter case. Names are limited to 100 characters, descriptions to 2,000 characters, and meta-prompts to 10,000 characters. The `type` value is stored as free-form text; the initial values are `Entertainment` and `Professional`.
- Bot data is stored in the relational database. In a relational design, these properties are typically represented as columns in a bot table; exact column types and schema are implementation details to define later.

## 7. Bots and conversations

- The service stores one current conversation history per user and bot. A user can start over by deleting that bot's current history; multiple retained histories for the same user-bot pair are not supported. A user may have current histories for different bots.
- A user selects an available model before sending the first message. For each message, the server sends the bot's meta-prompt as the system prompt, the conversation history in order, and the new user message to the selected model. The chat returns the complete reply in a single response.
- The selected LLM model can be changed during an ongoing conversation.

## 8. Models and LLMs

- The service connects to any API that is compatible with the OpenAI API; it is not tied to a specific provider. The initial integration will be tested with a local model served by Ollama.
- An LLM model record is stored in the database and includes at least the API base URL, API token, model name/identifier, and request cost in Botties.
- Model names are unique without regard to letter case among saved models. After deleting a model, an administrator can reuse its name in a new record with a new ID. The API base URL may be shared by multiple models. The request cost is a non-negative integer, so a zero-cost model is allowed.
- Administrators can create, view, update, and delete model records through the application interface. Deleting a model permanently removes its configuration and clears references to it in conversations and messages. Conversations and their messages remain, including the model name recorded for each successful reply. Users must select an available model before their next request in an affected conversation. Reusing the name leaves the old model references empty.
- The selected model's configured request cost determines the charge.
- The service waits up to 60 seconds for a model response. If no response arrives within that period, it returns a timeout error to the user.
- For other model/API errors, display a sanitized error in the chat interface with enough detail for local debugging. Keep credentials out of client-visible errors. If a model request fails, retain the submitted user message in history and omit the error and any assistant response.

## 9. Botties and payments

- Every new user starts with 100 Botties and receives the 50-Bottie login reward when the account is created, for an initial balance of 150 Botties. Grant subsequent rewards at successful sign-in after at least 24 hours have elapsed since the previous reward.
- The Bottie balance ranges from 0 to 2,147,483,647 inclusive. Apply a credit only when the entire amount fits. If a due reward would exceed the cap, sign-in succeeds with the current balance and the reward remains due. A package purchase that would exceed the cap returns `409 botties_balance_overflow`. New accounts initialize `last_daily_reward_at` when the initial reward is granted; later rewards update it when granted.
- Users can redeem promo codes for Botties; redemption rules are defined below.
- The fixed Bottie purchase packages are:

  | Botties | Price |
  |---:|---:|
  | 200 | $5 |
  | 500 | $10 |
  | 1,000 | $20 |

- Real payment processing is out of scope for the MVP. A user can add multiple cards, edit or delete any of their saved cards, and give each card a display name. Card fields are the card number, expiration month/year, and CVC; these values are stored in the database without format validation. No request is sent to a real payment provider. If a card has been added and the user selects a card purchase, the selected Botties package is added to the user's balance. Simulated package purchases and saving cards are included in the MVP. The application is test-only, must never be deployed to production, and must never be used with real payment card data; stored card values must be synthetic test data only.
- Reject a model request if the user's balance is below the selected model's request cost. Deduct the cost only after a successful response. Failed and timed-out requests leave the balance unchanged.
- Updating the Bottie balance and saving a successful conversation response do not need to be atomic for the MVP.
- Transaction history and additional balance limits are outside the MVP scope.

### Promo codes

- Promo codes are stored in a separate entity with the code, the number of Botties credited per redemption, and the expiration instant.
- Promo codes are added by direct database queries. Creating or managing promo codes through the application interface is out of scope for the MVP.
- Promo codes can be redeemed repeatedly by the same or different users while they remain unexpired. Redemption instances are not stored.
- Promo code values are unique without regard to letter case. The credited amount is a positive integer.

## 10. Administration and operations

### User and bot administration

- The MVP includes an administrator panel with two tabs:
  - **Users:** administrators can block and unblock users.
  - **Models:** administrators can manage LLM model records through the previously defined CRUD operations.
- Administrators can manage every bot through the shared [bot management workflow](#bot-management).
- An audit trail and a separate moderation interface are not required for the MVP.
- The hard-delete rules define data lifecycle behavior. The entry point for account deletion and the first-administrator setup will be defined during implementation.

### Deployment and configuration

- The application is for test use only, must never be deployed to production, and must never process real payment card data.
- Follow the 12-Factor App principles.
- The supported setup is local development. Runtime portability is a design goal. Containerized app deployment and Kubernetes are outside the MVP scope.
- Environment-specific configuration is provided through environment variables and read by the application at runtime/startup.

## 11. Next step

Define detailed use cases, access rules, API contracts, and acceptance cases during implementation. Keep intentional vulnerabilities clearly labeled in the specification.
