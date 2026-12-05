---
identity__uuid: 9ff21726-8738-436e-835d-d2f821327a4e
identity__type: particular
identity__created_at: 2026-11-22
identity__tags: []
relationships__is_a:
  - "[[Decision v1.0.0]]"
relationships__in_context_of:
  - "[[Kit]]"
relationships__originates_in:
  - "[[Issue #18 Event types ids and clock]]"
relationships__decided_by:
  - "[[Simeon Petkov]]"
relationships__about:
  - "[[Issue Loop v1.1.0]]"
  - "[[Milestone Loop v1.1.0]]"
properties__decided_on: 2026-11-22
properties__status: "active"
properties__kind: "rule"
properties__quote: "let's add flagging of security issues in the observe part of the loop. Also flagging things that will later have to be changed is also a thing, as well as potential performance bottlenecks. [...] bump version, milestone should get the same thing."
properties__author: agent:claude-opus-5-5
---
## Statement

The Observe phase of Issue and Milestone runs flags security issues, things that will have to change later, and potential performance bottlenecks. Each is a Letter in_context_of the run, with `type` set to `security`, `change-later` or `performance`. The change makes Issue Loop v1.1.0 and Milestone Loop v1.1.0; runs opened on v1.0.0 stay on it.

## Rationale

Review finds defects in the diff, but not the risks a change carries forward. As Letters, flagged items reach the Digest and the parent run's Observe. The Roadmap Loop is not changed.