# Traveler frontend

React single-page app for the technician tablet and the engineer/admin desktop. The screens follow the sketches in [docs/design.md §3](../docs/design.md#3-screen-sketches); the rules are in [docs/decisions.md](../docs/decisions.md).

Stack: Vite, React 19, TypeScript, React Router (library mode), TanStack Query, and openapi-fetch with types generated from the backend's OpenAPI spec. Tests use Vitest and Testing Library; lint is oxlint.

## Run

You need Node 22 (`.nvmrc`) and the backend running on port 8080.

```sh
# Terminal 1: the backend with demo data (H2, no Docker); needs JDK 21
cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=local

# Terminal 2
cd frontend
npm ci
npm run dev        # http://localhost:5173
```

Sign in as `tech`, `eng` or `admin` (password `traveler-demo`). Technicians land on the station screen and engineers and admins on the dashboard. Engineers can also open `/station`.

The dev server proxies `/api` and `/ws` to the backend, so the browser sees one origin: the session cookie, the CSRF cookie and the WebSocket origin check work without CORS. Set `VITE_BACKEND_URL` to proxy to another address.

| Script | |
|---|---|
| `npm run dev` | Dev server with the proxy |
| `npm run typecheck` | `tsc -b` |
| `npm run lint` | oxlint; warnings fail |
| `npm test` | Vitest (jsdom, `fetch` mocked) |
| `npm run build` | Typecheck, then a production build to `dist/` |
| `npm run gen:api` | Regenerate `src/api/schema.d.ts` from the spec |

## API types

`src/api/schema.d.ts` is generated from `backend/target/openapi.json` and committed. After a backend change to a controller or DTO:

```sh
cd backend && mvn test -Dtest=OpenApiTest   # writes target/openapi.json
cd ../frontend && npm run gen:api
```

CI regenerates the file from the spec that the same run's `backend-tests` job wrote, and fails if it differs from the committed copy.

The generator lives in its own package, `tools/openapi-gen/`, with exact versions. openapi-typescript 7 needs TypeScript 5, and the app uses TypeScript 7. `--alphabetize` keeps the output independent of the spec's path order.

Names in the client come from the spec. Wire names are snake_case, and operation ids are method name plus controller name, so renaming a controller method changes the client.

## Calling the API

```ts
import { api } from './api/client'
import { unwrap } from './api/errors'

const stations = await unwrap(api.GET('/api/v1/stations'))
await unwrap(api.POST('/api/v1/lots/{id}/quarantine', { params: { path: { id } }, body: { reason } }))
```

- **CSRF** (decisions.md §6): every write, login included, sends the `XSRF-TOKEN` cookie's value as `X-XSRF-TOKEN`. When the cookie is not set yet, the client first calls `GET /auth/csrf`, once, shared by concurrent writes. A write refused with 403 `FORBIDDEN` is retried once with a fresh token.
- **Errors:** `unwrap` throws an `ApiError` with `{status, code, message, details}` from the server's error body. The server writes `message` for the screen, so show it as-is with `<ErrorMessage error={…} />` and branch on `code`, never on the text. When the backend can't be reached (the proxy answers 502), the code is `NETWORK`.
- **Session:** `useMe()` holds the signed-in user. A 401 `UNAUTHENTICATED` from any query or mutation clears it, and the route guards send the screen to `/login`.
- **Station:** the station a tablet is at is kept in `localStorage` (`traveler.stationId`), per device. It survives sign-out and the next person's sign-in.
