---
identity__uuid: 41adbd37-a3cf-44a5-a5d6-f3b2c073893c
identity__type: particular
identity__created_at: 2026-12-07
identity__tags: []
relationships__is_a:
  - "[[System v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
relationships__decomposes_into:
  - "[[Khora engine]]"
  - "[[Event log]]"
  - "[[Graph datastore]]"
  - "[[External sources]]"
  - "[[Scope]]"
  - "[[CLI]]"
  - "[[Code schema]]"
properties__model: intended
properties__status: active
properties__external: false
properties__author: agent:claude-opus-5-5
---
## Description

khora as a whole: the engine, and the surfaces around it that exchange events. Anything that is not in the engine is a surface. The ecosystem of applications and the engine underneath them. Systems are built on khora as content: a model and the logic on it. External tools use khora: LLMs to interact with it, browsers to render the HTML it generates, game engines to run games.