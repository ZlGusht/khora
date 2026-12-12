---
identity__uuid: 5399161e-b85f-4c9c-b25e-6ed28acbf625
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

The surface that materializes state as a graph. Databases are a layer on top of the events, materializing state in different shapes; this is the first of them.

## Responsibility

Holds entities and their relationships as a graph, built from the events it receives.

## Interface

Receives events and interprets them into the graph.