---
identity__uuid: d5fb8d81-2e32-49ba-a2f5-4eb81152ebd1
identity__type: particular
identity__created_at: 2026-12-09
identity__tags: []
relationships__is_a:
  - "[[Decision v1.0.0]]"
relationships__in_context_of:
  - "[[Khora]]"
  - "[[System Model]]"
relationships__decided_by:
  - "[[Simeon Petkov]]"
relationships__about:
  - "[[Khora engine]]"
  - "[[External sources]]"
relationships__answers:
  - "[[Engine and events]]"
properties__decided_on: 2026-12-09
properties__status: active
properties__kind: design
properties__quote: "we're going to have an event bus that is going to be routing events and this is basically going to be the engine. The work of the engine is going to be to host some surfaces not all surfaces, as we might have external surfaces. Basically its goal is to host surfaces and route events between those."
properties__author: agent:claude-opus-5-5
---
## Statement
The engine is an event bus. It hosts some surfaces, but not external ones, and routes events between surfaces. Surfaces exchange events through the engine.