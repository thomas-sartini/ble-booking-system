# Web Architecture

The web app is the user interface for booking and administration. Users search resources, book them, start a walk-in, manage their bookings, invoices and devices. Admins also manage resources, terminals, users, bookings and invoices, resolve receipt conflicts and read the audit log. The web app never communicates with a terminal; check-in and check-out happen only in the mobile app.

The web app is a pure client: **the backend enforces every rule and permission**. The web app only hides actions that cannot succeed and shows the backend's decision.

## Stack

| Area | Choice | Reason |
|---|---|---|
| Framework | React 19 with TypeScript | Component model the team knows; types shared with the API responses. |
| Build | Vite | Fast development server, static build output. |
| Routing | React Router | Client-side navigation with protected route groups. |
| UI | Tailwind CSS with shadcn/ui components (Radix) | Accessible building blocks (dialogs, menus, sidebar) without a heavy design framework; light and dark theme. |
| Tests | Vitest, Testing Library, Mock Service Worker (MSW), Playwright | Component tests against a mocked API, end-to-end tests against a running backend. |
| Hosting | nginx serving the static files | No server-side code; see [deployment](deployment.md). |

No additional state library is used. The only global state is the logged-in user; all other data is loaded per page from the backend.

## Structure

```text
web/src/
├── pages/       # one component per route
├── components/  # layout, navigation, dialogs, shared views; ui/ holds the shadcn components
├── services/    # API client and one service per backend area (bookings, admin, invoices, …)
├── context/     # AuthContext: logged-in user, login and logout
├── hooks/       # useLoad: loading, error and reload state for a page
├── utils/       # formatting and client-side helpers (time slots, prices, roles)
└── mocks/       # MSW handlers and an in-memory store for development and tests
```

## Navigation and screens

All pages except login, registration and password reset are inside a protected layout with a sidebar. Admin pages are a second protected group.

| Area | Routes | Content |
|---|---|---|
| Public | `/login`, `/register`, `/reset-password` | Login, accepting an invitation, setting a new password |
| User | `/resources`, `/resources/:id` | Resource catalogue, availability calendar, booking and walk-in |
| | `/bookings`, `/bookings/:id` | Own bookings, details, extend and cancel |
| | `/invoices`, `/invoices/:id` | Own invoices with PDF download |
| | `/account/devices` | Registered smartphones, revoke a device |
| Admin | `/admin/resources`, `/admin/terminals` | Resources with opening windows and prices, terminal registration and provisioning |
| | `/admin/bookings`, `/admin/users` | All bookings with cancellation, users and invitations |
| | `/admin/receipt-conflicts`, `/admin/audit-log`, `/admin/invoices` | Conflicts from terminal receipts, audit log, all invoices with payment status |

The route guards only improve usability: a user without a token is sent to the login, and a non-admin sees "access denied" on admin pages. The backend checks the same permissions on every request and answers `401` or `403`.

## Backend integration

- **API client.** All requests go through one client that adds the access token, sends and parses JSON, and turns error responses into an `ApiError` with the backend's error `code` ([error contract](../specs/api/rest-api.md)).
- **Token refresh.** On a `401`, the client refreshes the session once with the refresh token and repeats the request. Parallel requests share the same refresh. If the refresh fails, the user is logged out.
- **Loading data.** Each page loads its data through a small hook that tracks the states *loading*, *error* and *ready* and cancels outdated requests, so a slow old response cannot overwrite a newer one.
- **Error messages.** The UI maps the error `code`, not the text, to a message. When an action fails because the data changed in the meantime (for example, a booking was cancelled in another tab), the page shows the reason and reloads.
- **Mock mode.** In development, MSW can replace the backend (`VITE_USE_MOCKS=true`). The production build fails if the mock worker ends up in it.

## States and feedback

Every page handles the same four states in the same way: loading indicator, error view with retry, empty state with a hint, and the content. Destructive actions (cancel, revoke a device, deactivate a resource) need a confirmation dialog. Success and failure of actions are reported with short toast messages.

## Testing

| Level | What | Tools |
|---|---|---|
| Component and page tests | Pages, dialogs, role-dependent visibility, error handling, time helpers | Vitest, Testing Library, MSW |
| End-to-end tests | Login, booking as student and staff, conflicts, session handling against a running backend | Playwright |

The GitHub pipeline runs linting (oxlint), the type check and build, and all component tests for every pull request. The end-to-end tests are run locally before a release, because they need a backend with a database. They are described in [end-to-end tests](end-to-end-tests.md#web-booking-flows).

Code: [`web`](../../web) · API: [REST API](../specs/api/rest-api.md)
