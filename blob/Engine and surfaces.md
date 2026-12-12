---
identity__uuid: 29db3389-2e89-4c38-beb6-de21cbc2ff41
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
  - "[[Khora]]"
  - "[[Khora engine]]"
  - "[[Core ontology]]"
  - "[[Event log]]"
  - "[[Graph datastore]]"
  - "[[External sources]]"
  - "[[Scope]]"
properties__decided_on: 2026-12-07
properties__status: active
properties__kind: design
properties__quote: khora works with surfaces that exchange events and things like the scopes, datastores incl. the event log and external ones are surfaces … anything that is not in the engine is a surface … the core ontology is what is written inside the kernel aka engine
properties__author: agent:claude-opus-5-5
---
## Statement

khora is an engine and the surfaces around it. The engine is the kernel: the core ontology is written inside it. Everything that is not in the engine is a surface: scopes, and datastores, including the event log and external datastores. Surfaces exchange events. Together with events as the unit of khora, this is the core of khora's architecture.