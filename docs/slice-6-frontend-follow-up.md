# Slice 6 frontend follow-up for navigation and administration

**Status** — Implemented.

Move bot management into the shared header, use the catalog’s work area width across the application, and make the model list the first screen in Administration. [Slice 6 implementation plan](slice-6-implementation-plan.md) · [Release plan](plan.md#6-start-and-continue-a-basic-chat)

## 1. Move My Bots into the shared header

1. Add a **My Bots** link to `/bots` next to **Account** and **Sign out** for every active signed-in account. Keep **Administration** in the header for administrators. Remove the duplicate **Manage bots** links from the Account and Administration page bodies. Use **My Bots** as the heading on the default bot management view. [Shared header](../frontend/src/app/AppHeader.tsx) · [Protected pages](../frontend/src/auth/ProtectedPage.tsx)
2. Open the signed-in account’s own bots by default, including for administrators. Offer administrators an **All bots** link on the bot management page and a **My Bots** link back from that view. Use `/bots?view=all` for the administrator view so it can be reopened. A regular account opening that URL still gets its own bots. Each view uses the existing bot management workflow. [Bot management permissions](product-specification.md#bot-management)
3. Add an optional `scope=mine` query parameter to the managed-bot list contract. Derive the owner from the active session and apply the filter before sorting and pagination. **My Bots** requests this scope, while the administrator’s **All bots** view uses the existing list request. With the parameter omitted, the API continues to return the caller’s current management scope. Start on the first page when switching views. [OpenAPI contract](openapi.yaml) · [Collection conventions](api-conventions.md#collection-queries)

## 2. Share the catalog work area width

Use one shared app layout for the catalog, bot details, chat, Account, My Bots, and Administration. Set its maximum content width to the catalog’s current `54rem` and retain the shared page gutters. Use the narrow `26rem` layout for Sign In and Registration. Replace the catalog- and chat-specific width rules with this shared layout so headers and content align across routes. Let the header wrap at small viewport widths. [App layout](../frontend/src/app/App.tsx) · [Shared styles](../frontend/src/app/auth.css) · [Catalog styles](../frontend/src/catalog/catalog.css)

## 3. Open Administration on the model list

1. Render the model list immediately on `/admin` after the administrator session check. Remove the single **Models** tab and its tab controls. Put **Add model** above the list, where it is available for an empty list as well.
2. Show one row per model with its name, API base URL, request cost in Botties, provider, and an **Edit** action. Display `0 Botties` for a zero-cost model and **Unspecified** when the provider is absent. Use the existing administrator model list response. Give each Edit action an accessible name that identifies its model. Allow long URLs to wrap and keep row labels and actions readable on narrow screens. [Model API client](../frontend/src/models/modelApi.ts)
3. Open the existing form directly from **Edit**, using the selected model’s current details. Keep **Add model** connected to the existing create form. Return to the list on cancel and reload it after saving. Keep model details available from the model name and retain connection testing and confirmed deletion through the existing workflows. Keep loading, retry, empty, and pagination states on the list. [Model management](../frontend/src/models/ModelManagement.tsx) · [Model form](../frontend/src/models/ModelForm.tsx)

## Acceptance checks

- Verify header links for visitors, regular users, and administrators. Check that **My Bots** opens the owned list, administrators can switch to **All bots**, and regular accounts still see their own bots on a direct visit to the all-bots URL. Cover owner filtering before pagination and the existing default list behavior with in-process API tests.
- Check the shared layout selection for every route, including direct visits to Chat and Administration and the narrow Sign In and Registration pages.
- Verify that Administration opens on the list, **Add model** appears above it, and every row displays the requested fields and opens the matching form through **Edit**. Cover zero cost, an absent provider, pagination, retry, and the existing create, connection test, and delete flows with programmatic frontend tests.
- Run frontend lint, formatting, Vitest, and build checks. Run `mvn verify` for the managed-bot scope change. Update the README navigation walkthrough and the managed-bot API contract when implementing the follow-up. [Development checks](../README.md#development-checks)
