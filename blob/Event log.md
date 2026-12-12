---
identity__uuid: c668aecb-be0a-40f3-9856-8aa951f76f2f
identity__type: particular
identity__created_at: 2026-12-07
identity__tags: []
relationships__is_a:
  - "[[Container v1.0.0]]"
relationships__in_context_of:
  - "[[Khora]]"
  - "[[System Model]]"
properties__model: "intended"
properties__status: "active"
properties__author: agent:claude-opus-5-5
---
## Description

The surface that records every event. Trails are encoded in it.

## Responsibility

Holds every event. Replay is not required now, but must remain possible from the log.

## Interface

Receives the events the other surfaces emit.