# Project Memory

> When a new decision **contradicts** an existing
> memory note, do NOT silently override it.
> Instead: surface the conflict, quote the
> existing memory, explain how the new decision
> differs, and ask for explicit confirmation
> before updating. **Do NOT take any action** —
> no tool calls, no file writes — until confirmed.

- [GraalVM native worker build](references/graalvm-native-worker.md) — native binary needs any GraalVM-based JDK; build/test entry points
- [Native build pitfalls](references/native-build-pitfalls.md) — changes that silently break the native image while the JVM build keeps working
- [Temporal SDK + Nitro production bundling fix](references/temporal-sdk-nitro-prod-bundling.md) — inline @temporalio/*, protobufjs and long
- [npm overrides policy for the Nuxt apps](references/npm-overrides-policy.md) — one entry only: protobufjs, tracking @temporalio/proto
- [Compose healthchecks live only on the temporal service](references/compose-healthchecks.md) — temporal's gates every depends_on
- [Casper info panel mirrors make endpoints](references/casper-info-panel-endpoints.md) — `make endpoints` owns the app URLs; up/down targets sync them into the panel
- [make -n runs recipe lines containing $(MAKE)](references/makefile-dry-run-runs-recursive-make.md) — dry-running `dev` really launches the stack and hangs
- [Temporal UI enrichment behaviour and limits](references/temporal-ui-enrichment-limits.md) — current details are last-write-wins per workflow task; size caps
