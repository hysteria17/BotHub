# Backend refactoring plan

Start with the chat history query. It is the smallest change and removes a database join on every history page. The next two steps simplify pagination and input validation while preserving the [API contract](api-conventions.md). The balance cap in step 4 can be implemented independently.

## 1. Check bot publication directly when reading chat history

`ChatTransactions.history` calls `findPublished` and discards the returned catalog detail. That query joins the owner row to read the username. Add the Spring Data derived method `boolean existsByIdAndPublishedTrue(long id)` to `BotRepository` and use it inside the existing repeatable-read history transaction. Keep the detail query for the public catalog, where the username is displayed.

Verify with `ChatPostgresTest` that a published bot with no conversation returns empty history, a published bot with messages returns that user's history, and missing and unpublished bots produce the same 404. Inspect the generated existence query once to confirm it reads only the bots table.

## 2. Pass one pagination type from the API to the repository

`BotQueries` and `ModelQuery` both parse a `CollectionQuery<F>`, copy every sort term, and rebuild the same page and size in feature-specific records. Keep the bot and model sort-field enums and their allowed API names. Return the typed `CollectionQuery` from both parsers, update their service and repository callers, then remove `BotPageQuery`, `ModelPageQuery`, and their duplicate order records. Update the catalog's default-page comparison to use the shared type.

Run the bot and model HTTP and PostgreSQL tests and `CatalogPageCacheTest`. Check unknown and repeated parameters, case-insensitive name ordering with the ID tie-breaker, owner and search filters, and the extra row used for `hasNext`. The maximum page at size 100 must pass offset `214748364700` to PostgreSQL and return an empty page with the requested page number. The default catalog page must still qualify for caching.

## 3. Parse resource IDs once and report errors at the call site

Change the shared positive-ID parser to return `OptionalLong`. Path handlers can use `orElseThrow` with their existing endpoint error. In `ChatInput` and `PaymentInput`, append the existing field issue when parsing yields an empty result. This removes the construction and immediate catch of a validation exception for each malformed body ID.

Use the HTTP tests to check that a malformed path ID returns 400 and that invalid body IDs return 422 alongside other field errors. Cover zero, leading zeros, signs, the maximum signed BIGINT and overflow. Preserve the distinction between an omitted optional chat model ID and an explicitly invalid value.

## 4. Skip credits that would exceed the maximum balance

Use the existing `BottiesBalance.maximum` of 2,147,483,647 Botties as the inclusive cap. Apply a credit in full when it fits. If it would cross the cap, credit zero Botties. Spending frees capacity for future credits. This value matches the PostgreSQL integer column and the [API schema](openapi.yaml).

Record this rule in the [product specification](product-specification.md) and document the skipped reward in the sign-in contract. Under the existing account write lock, check whether the credit fits before adding it. A sign-in with valid credentials succeeds even when the due 50-Bottie reward would cross the cap. Advance `lastDailyRewardAt` and emit the reward event only when the credit succeeds. For a package purchase that exceeds the cap, return the existing `409 botties_balance_overflow` response.

Verify in `AccountPostgresTest` that exactly 50 Botties of headroom allows the full reward, while 49 or zero leaves the balance and reward timestamp intact. After spending enough Botties, the next eligible sign-in grants the full reward once. Check session creation in `AuthenticationHttpTest` and cover purchases that reach and exceed the cap in `PaymentPostgresTest`.

## Verification

Run `mvn verify` from `backend/` after each implementation step. Run the affected PostgreSQL tests against scratch schemas on the existing local instance using the [integration test instructions](../README.md#run-the-postgresql-integration-tests). Report service-dependent checks separately from the default Maven suite.
