---
identity__uuid: 711968fe-4740-44ed-8d3f-7a9db726edc8
identity__type: particular
identity__created_at: 2026-11-28
identity__tags: []
relationships__is_a:
  - "[[Decision v1.0.0]]"
relationships__in_context_of:
  - "[[Kit]]"
relationships__decided_by:
  - "[[Simeon Petkov]]"
relationships__about:
  - "[[Issue Loop v1.1.0]]"
properties__decided_on: 2026-11-28
properties__status: "active"
properties__kind: "rule"
properties__quote: "include a canvas that contains an architectural diagram of the current state of the project, which should be updated in the process of every issue loop."
properties__author: agent:claude-opus-5-5
---
## Statement

`dashboards/Architecture.canvas` shows the code as it stands: its modules, their main types, how an action becomes an event, and what is open. Every Issue run updates it in Observe to the code on the run's branch.

## Rationale

The ADRs and specs say what khora should be; nothing showed what the code is. Updating the canvas in Observe keeps it in step with each change. It is a dashboard, rendered by the kit, so it lives in `dashboards/`; `canvas/` is the team's own.