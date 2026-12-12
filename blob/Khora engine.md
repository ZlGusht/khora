---
identity__uuid: 99448a91-ecbb-4c84-acea-85e32d387886
identity__type: particular
identity__created_at: 2026-12-07
identity__tags: []
relationships__is_a:
  - "[[Container v1.0.0]]"
relationships__in_context_of:
  - "[[Khora]]"
  - "[[System Model]]"
relationships__decomposes_into:
  - "[[Core ontology]]"
properties__model: "intended"
properties__status: "active"
properties__author: agent:claude-opus-5-5
---
## Description

The kernel of khora. The core ontology is written inside it. Everything that is not in the engine is a surface. Content is external to the engine: models and the logic on them (modules) are content.

## Responsibility

Holds the core ontology. Domain systems and LLMs are not its job: they are content or consumers.