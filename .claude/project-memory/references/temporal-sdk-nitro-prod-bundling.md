---
name: "Temporal SDK + Nitro production bundling fix"
description: "Nuxt prod node-server requires @temporalio/*, protobufjs and long inlined via nitro.externals.inline"
type: project
---

# Temporal SDK + Nitro production bundling fix

The Temporal TypeScript SDK (`@temporalio/*`) and `protobufjs` are CommonJS
packages with no `exports` map that use extensionless subpath imports (e.g.
`@temporalio/common/lib/errors`). Nuxt/Nitro's production node-server output
(`node .output/server/index.mjs`) crashes at runtime with `ERR_MODULE_NOT_FOUND`
because Node's strict ESM resolver does not add extensions for bare-specifier
subpaths. The failure is independent of the SDK and Node versions.

The required fix lives in `nuxt.config.ts` of both `frontend/` and `backoffice/`:
set `nitro.externals.inline` to the full consistent set — `@temporalio/client`,
`@temporalio/common`, `@temporalio/proto`, `@temporalio/activity`,
`@temporalio/envconfig`, `protobufjs` and `long`. `@grpc/grpc-js` stays external
(it is a resolvable root import).

**Why:** Partial inlining fails. `@temporalio/common` and `@temporalio/proto`
must be inlined together or `common` reads an undefined proto namespace
(`Cannot read properties of undefined (reading 'api')`). `long` must be inlined
together with `protobufjs`: protobufjs resolves Long.js through a lazy
`require("long")` that esbuild only rewrites when `long` is part of the bundle.
With `long` external that require throws, protobufjs swallows the error in a
`catch`, `util.Long` is `null`, and int64 protobuf fields decode as plain
numbers instead of Long instances — `client.workflow.list()` then fails with
`TypeError: raw.historyLength.toNumber is not a function`. The backoffice
`GET /api/reviews` route is the only route that reaches that decode path, so the
frontend can answer normally while the backoffice is broken.

**How to apply:** Keep the `nitro.externals.inline` list intact when editing
either `nuxt.config.ts`. Nitro matches string entries in that list but NOT
RegExp entries, so use explicit package-name strings. Always validate the
production server itself (`node .output/server/index.mjs`, or `docker compose`),
never just `nuxt build` or `npm run dev` — dev mode (Vite) resolves leniently
and `/healthz` is a static route, so both hide these failures. A fast local
check: `TEMPORAL_ADDRESS=localhost:7233 NITRO_PORT=<port> node
.output/server/index.mjs`, then `POST /api/applications/start` against the
frontend and `GET /api/reviews` against the backoffice.
