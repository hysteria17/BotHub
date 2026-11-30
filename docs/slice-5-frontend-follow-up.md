# Slice 5 frontend follow-up for home navigation and session display

**Status** — Implemented.

The public bot catalog at `/` is BotHub’s home page. Visitors, signed-in users, and administrators should be able to reach it from every page. Home and public bot details should load immediately and show account navigation once the current session has been checked. [Slice 5 implementation plan](slice-5-implementation-plan.md#4-build-the-public-react-catalog-and-details) · [Product specification](product-specification.md#bot-catalog-and-direct-access)

## Original behavior

- The shared `App` rendered the BotHub title as plain text. Administration, account, and bot management had local links between protected pages and lacked a home link. Public bot details already offered a link to the catalog. [App](../frontend/src/app/App.tsx) · [Protected page](../frontend/src/auth/ProtectedPage.tsx) · [Bot detail](../frontend/src/catalog/BotDetail.tsx)
- When a user opened `/`, the frontend rendered the catalog and always showed **Sign in**. Only protected pages queried `GET /api/v1/users/me`. A full page load discarded React state, and the public header had no session state to restore. A valid administrator session could therefore look signed out on the home page. [Catalog](../frontend/src/catalog/BotCatalog.tsx) · [Account access check](../frontend/src/auth/authApi.ts)
- In the reported case, the administrator session persisted when returning from the home page to administration. The home page’s fixed **Sign in** link gave the impression that the session ended.

## Frontend changes

1. Add a shared header in `App` with a clearly labeled **BotHub home** link to `/`. Render it on the catalog, bot detail, sign-in, registration, account, administration, and bot management pages, including while protected pages check access or display an error. Use a same-origin anchor so the browser keeps the current host and supports keyboard navigation and opening in a new tab.
2. Move session restoration into shared frontend state and reuse `GET /api/v1/users/me` for each full page load. Load public catalog and detail data in parallel with the session request. Keep **BotHub home** visible while the check runs and show a retry action if a network or server error prevents a result. Once the check succeeds, render the actions below.
3. Have protected pages consume the same session result and derive their route access from it. Redirect to sign-in on a protected page when the session is missing. Show access denied when the account lacks permission for the route. Keep public pages available across all session outcomes. Feed successful username changes and confirmed session loss into the shared state.
4. Connect the header’s **Sign out** button to the existing CSRF-protected logout flow. Clear the shared session and go to `/sign-in` when sign-out succeeds or the session has already ended. Show a retryable error if sign-out fails. Preserve the existing destinations after sign-in.
5. Remove the catalog’s fixed **Sign in** link and any duplicate account actions now provided by the shared header. Keep the detail back link and URL-based catalog search and pagination.

### Header actions by session state

**BotHub home** links to `/` for every visitor.

| Session state | Account actions |
| --- | --- |
| Anonymous | **Sign in** → `/sign-in` |
| Signed-in user | **Account** → `/account`, **Sign out** |
| Administrator | **Account** → `/account`, **Administration** → `/admin`, **Sign out** |

## Acceptance checks

- Use programmatic frontend tests to verify the home link across routes and the exact account actions for each of the three session states. Verify the header during session loading and when a check fails.
- Cover administration → home → administration and direct home entry with a valid administrator session. Verify that the home header shows the administrator actions and that browsing sends no logout request. Exercise **Sign out** from the catalog for a regular user and an administrator. Verify that the session ends, the app opens `/sign-in`, and revisiting home shows the anonymous actions.
- Verify that public catalog and detail requests proceed while session restoration is pending. A `401`, `403`, or temporary session-check failure must leave those pages usable. Verify that the protected routes still enforce their existing access outcomes.
- Check that catalog search and pagination survive reload and browser back or forward navigation. Run frontend lint, formatting, Vitest, and build checks. Use in-process or programmatic checks for any session investigation that needs a running application. [Development checks](../README.md#development-checks)
