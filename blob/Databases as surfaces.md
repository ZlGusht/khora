---
identity__uuid: 6ed5936b-517b-452c-ab81-2ef01f774f22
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
  - "[[Event log]]"
  - "[[Graph datastore]]"
properties__decided_on: "2026-12-07"
properties__status: "active"
properties__kind: "design"
properties__quote: "databases are a layer on top, they are for the materialization of state in different shapes. start with two dbs as a surface, expand on need [paraphrased]"
properties__author: agent:claude-opus-5-5
---
## Statement

Databases are a layer on top of the events, materializing state in different shapes. khora starts with two of them as surfaces, the event log and the graph datastore, and adds more when needed.