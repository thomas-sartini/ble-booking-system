# Web app

React and TypeScript single-page app for booking and administration, built with Vite, Tailwind CSS and shadcn/ui. Structure, screens and testing are described in the [web architecture](../docs/architecture/web.md); running the whole system in the [local setup](../docs/local-setup.md).

## Project scripts

Run from `web/`:

| Command | What |
|---|---|
| `npm ci` | Install dependencies |
| `npm run dev` | Dev server on http://localhost:5173 |
| `npm run build` | Type check and production build |
| `npm run lint` | Oxlint |
| `npm test` | Vitest (React Testing Library + MSW), runs once |
| `npm run test:watch` | Vitest in watch mode |
| `npm run e2e` | Playwright end-to-end tests against a running backend, see [end-to-end tests](../docs/architecture/end-to-end-tests.md#web-booking-flows) |

## Configuration

Copy `.env.example` to `.env.local`.

- `VITE_API_URL`: backend base URL, default `http://localhost:8080`.
- `VITE_USE_MOCKS`: `true` starts the MSW service worker in the browser, so the app runs without a backend.

## Mock API

`src/mocks/` holds MSW handlers that follow the [REST API](../docs/specs/api/rest-api.md). The same handlers serve the tests (`src/mocks/server.ts`) and the dev server (`src/mocks/browser.ts`).

```bash
VITE_USE_MOCKS=true npm run dev
```

Any non-empty login works. The mock user is a staff member, so all seed resources are visible. The mocks are loaded only when `VITE_USE_MOCKS=true` and are not part of normal bundles. If `public/mockServiceWorker.js` is ever missing, regenerate it with `npx msw init public/ --no-save`.
