# Slice 5 implementation plan for the public bot catalog

**Status — Completed.**

Visitors can browse and search published bots from the home page and open a bot's details before chat becomes available in slice 6. This slice reuses the username and bot data from slices 2 and 4 and introduces a Redis cache for the default catalog page. [Release plan](plan.md#5-browse-and-search-the-public-bot-catalog) · [Product specification](product-specification.md#bot-catalog-and-direct-access) · [OpenAPI contract](openapi.yaml)

## 1. Add PostgreSQL catalog queries

1. Add public read projections within the existing bot feature. Select `id`, `name`, and `description` for cards. For details, join `bots.user_id` to the owner row and select its current `username` as `author`. Require `published = true` in both queries. Use the existing tables and preserve IDs as decimal strings at the API boundary. [Bots domain model](entity-domain-model.md#bots)
2. Normalize `q` by trimming surrounding whitespace. An omitted or blank value selects the published catalog. For a non-empty value, match a case-insensitive substring in either the name or description using PostgreSQL `ILIKE`. Bind the search pattern as a query parameter and escape percent, underscore, and the escape character before adding the substring wildcards.
3. Apply publication and search filters before sorting and paging. Reuse the bot sort fields and collection parser where practical. Default to numeric ID ascending. Sort names case-insensitively and append ID ascending when the request omits ID from its sort. Calculate the offset using a 64-bit value and fetch one extra row to compute `hasNext`. Return the effective page and page size even when the result is empty. [Collection query conventions](api-conventions.md#collection-queries)

## 2. Implement the public catalog API

1. Add read handlers in the bot feature and keep HTTP parameter parsing separate from data access and caching. Configure Spring Security to allow the catalog reads without a session or CSRF token. Keep the bot management routes protected by the existing active-account and ownership checks. [Authentication architecture](architecture.md#authentication-and-authorization)
2. Validate the request before checking the cache. Accept `q`, `page`, `pageSize`, and `sort` on the list endpoint. Return `400 invalid_query_parameter` for an unknown or repeated parameter or an invalid value. Validate the detail ID as a positive decimal `BIGINT` and return `400 invalid_bot_id` for invalid IDs. Reuse the existing Problem Details responses. [OpenAPI contract](openapi.yaml)
3. Include `Cache-Control: no-store` and a fresh `X-Request-ID` on each response, including Redis hits. Log collection requests under the static route and detail requests under the route template. Keep search text, bot content, usernames, cookies, and Redis credentials out of logs. [Logging architecture](architecture.md#logging)

| Operation | Implementation |
| --- | --- |
| `GET /api/v1/catalog/bots` | Return `200` with public cards in `items` and the `page`, `pageSize`, and `hasNext` metadata. An empty result is a successful page. |
| `GET /api/v1/catalog/bots/{botId}` | Return `200` with the card fields and `author` from PostgreSQL. Missing and unpublished bots produce the same `404 bot_not_found`. |

## 3. Cache the default catalog page in Redis

1. Use Spring Cache with the existing Spring Data Redis dependency and local Redis configuration. Store the current JSON entry for the effective query `page=0`, `pageSize=25`, `sort=id`, with empty search. Explicit defaults and a blank search share the same key. Store only the public cards and page metadata, including a successful empty page. Use a 60-second TTL from the time of the fill. Hits leave the expiration time in place. Details, non-empty searches, different page sizes, later pages, and alternative sort orders query PostgreSQL directly. [Local infrastructure](../README.md#local-infrastructure)
2. On a miss, query PostgreSQL and populate Redis with the successful result. Bound Redis connection and command times so Redis failures fall back promptly to PostgreSQL. Treat an unreadable entry as a miss. A failed fill still returns the successful PostgreSQL result. Log a warning for cache failures without including exception details.
3. In the bot management service, detect when a write changes what the catalog can show. Invalidate the cache after commit for publication, unpublication, deletion of a published bot, and edits to a published bot's name or description. An unpublished-only edit, an unchanged public card, or a rolled-back write leaves the cache intact. A username change is reflected by the next detail query.
4. Switch to a new cache key after each catalog-changing commit and on backend startup. An in-flight fill uses its original key, while later requests read from the new key. This keeps invalidation independent of Redis availability. Redis expires retired keys through the page TTL.

## 4. Build the public React catalog and details

1. Render the catalog at `/` without waiting for session restoration. Make sign-in reachable from the catalog. Use `/catalog/bots/{botId}` for the public detail page so it can be opened directly. Link each card to its detail and offer a way back to the catalog.
2. Add a labeled search field and previous and next controls. Keep the submitted search and page in the URL so reload and browser navigation restore the same results. Start a changed or cleared search on page 0 and carry the submitted query across pages. Use the API's default sort for the catalog UI and use `hasNext` to decide when the next control is available.
3. Show a loading state, an empty catalog state, a no-match state for searches, and a recoverable request error. Prevent a superseded request from overwriting current results. Render bot names, descriptions, and author names as text.
4. Show the name, current author, and description on the detail page. Give unavailable bots a clear state when the API returns `404`. Render **Start chat** as an enabled button that leaves the visitor on the detail page and sends no request. The chat action arrives in slice 6. [Release plan](plan.md#6-start-and-continue-a-basic-chat)

## 5. Verify the slice

- **HTTP tests.** Use in-process MockMvc and synthetic fixtures. Verify anonymous list and detail reads, defaulted and explicit queries, malformed or repeated parameters, invalid IDs, empty pages, and the same `404` for missing and unpublished bots. Assert the exact public fields, request ID, and no-store header. Run the existing bot management checks for session, CSRF, and ownership.
- **PostgreSQL tests.** Use scratch schemas on the existing instance. Check that search matches names and descriptions regardless of case, treats wildcard characters literally, and filters unpublished bots before paging. Exercise numeric ID and case-insensitive name ordering, page boundaries, and a username change between two detail reads. [PostgreSQL test setup](../README.md#run-the-postgresql-integration-tests)
- **Redis tests.** Verify a miss followed by a hit, caching an empty first page, the TTL and reload after expiry, and complete bypass for every ineligible query and bot detail. Cover failed reads and fills, including database fallback. Use controlled transaction and cache timing to verify invalidation after commit, cache retention after rollback, and a fill overlapping a catalog write. Check publish, unpublish, published-card edits, and deletion. Use a unique test key when exercising the existing Redis instance and remove only test keys.
- **React tests.** Use Vitest with programmatic rendering and mocked API responses. Cover anonymous home and detail entry, changing or clearing search, pagination, loading and empty states, request failure, and the unavailable detail state. Verify that clicking **Start chat** leaves the page in place without issuing a request.
- **Repository checks.** Run `mvn verify` from `backend/` and `npm run lint`, `npm run format:check`, `npm test`, and `npm run build` from `frontend/`. Reuse existing PostgreSQL and Redis instances for integration checks. Record any service-dependent checks that could not run. Document the implemented cache behavior in the architecture and add the integration test invocation to the README. [Development checks](../README.md#development-checks)
