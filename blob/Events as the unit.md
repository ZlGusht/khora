---
identity__uuid: fd215fb3-ef28-422b-a02c-e9c49482f506
identity__type: particular
identity__created_at: 2026-12-07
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
  - "[[Event log]]"
  - "[[Graph datastore]]"
properties__decided_on: "2026-12-07"
properties__status: "active"
properties__kind: "design"
properties__quote: "We keep the event architecture: we have surfaces (containers) that interact with each other by emitting and receiving events. Events are the unit of khora. Each surface owns their interpretation of events."
properties__author: agent:claude-opus-5-5
---
## Statement

Events are the unit of khora. Surfaces interact by emitting and receiving events, and each surface owns its interpretation of the events. The rework keeps this event architecture.