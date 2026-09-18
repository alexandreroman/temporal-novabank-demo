---
name: "npm overrides policy for the Nuxt apps"
description: "Both Nuxt apps carry exactly one override, protobufjs, tracking the range @temporalio/proto requires"
type: feedback
---

# npm overrides policy for the Nuxt apps

`frontend/package.json` and `backoffice/package.json` are byte-identical
dependency manifests apart from the `name` field, and both carry exactly one
`overrides` entry: `protobufjs`. Every manifest edit applies to both files so
they stay identical.

That entry tracks `@temporalio/client`: it must satisfy the range
`@temporalio/proto` depends on. Known-good pairing: `@temporalio/client
^1.24.0` with `protobufjs ^8.8.0`. When bumping the SDK, read the required
range with `npm view @temporalio/proto@<version> dependencies` and move the
override in the same commit, in both apps.

**Why:** this override earns its place by collapsing the tree to one copy of
protobufjs. `@grpc/proto-loader`, reached through `@grpc/grpc-js`, depends on
`^7.5.5` while `@temporalio/common` and `@temporalio/proto` depend on `^8.7.1`;
unconstrained, npm installs three copies. A single copy is required here
because protobufjs is inlined into the Nitro bundle, where duplicates break the
same CJS interop the `util.Long` wiring depends on — see
[Temporal SDK + Nitro production bundling fix](temporal-sdk-nitro-prod-bundling.md).
No other override is carried: npm applies an override to the whole tree instead
of reconciling it with the transitive requirement, so a caret override doubles
as a ceiling inside the major and can block a version a future dependency
requires.

**How to apply:** add an override only once a resolved tree proves it changes
something — compare `npm install --package-lock-only` with and without the
entry, and run `npm audit` both ways. An entry that resolves the same version
either way is a latent ceiling with no benefit, and one that raises a package
past the range its dependent declares needs a reason stronger than tidiness.
Regenerate both lockfiles with `npm install` and commit them with the
manifests. `make check` never catches a wrong protobufjs range, which surfaces
only when the production node-server runs, so also run the production-server
check from the bundling note.
