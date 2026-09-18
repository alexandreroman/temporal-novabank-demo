---
name: "Temporal UI enrichment behaviour and limits"
description: "Current details are last-write-wins per workflow task; summary/details size caps and where they are documented"
type: reference
---
# Temporal UI enrichment behaviour and limits

`Workflow.setCurrentDetails()` is last-write-wins **per workflow task**: when several calls happen in the same task (for example a signal handler followed by an async watcher reacting to it), only the final value is persisted and shown in the UI. Static summaries are capped at 200 bytes and static details at 20K bytes; current details have no documented cap. Activity summaries need Temporal UI v2.34.6+ to show on the Timeline. The UI renders a subset of Markdown: GFM task lists (`- [x]` / `- [ ]`) are not supported and show up as literal bracket text, so a checklist marks its state with emoji (✅ / ⬜) inside a plain bullet list. Authoritative source: https://docs.temporal.io/develop/java/platform/enriching-ui

**Why:** a details refresh that is not the last one of its workflow task is invisible, which makes the panel advertise stale state while search attributes are correct. Summaries interpolating free-form user input can silently exceed the 200-byte cap.

**How to access:** read the published value with `temporal workflow query --workflow-id <id> --type __temporal_workflow_metadata -o json | jq -r '.queryResult[0].currentDetails'`. When adding a details refresh, make sure it runs last in its workflow task, and truncate any user-supplied text interpolated into a summary.
