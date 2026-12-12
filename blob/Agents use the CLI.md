---
identity__uuid: 7a1275a4-9504-40e0-ac32-ac38ca58720e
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
  - "[[Agent interface]]"
  - "[[CLI]]"
relationships__answers:
  - "[[How agents connect]]"
properties__decided_on: 2026-12-09
properties__status: active
properties__kind: design
properties__quote: "agents at this point can simply use the CLI. This means that agents are only going to be hosted internally and they cannot access external cores, which is fine for now and is actually desirable."
properties__author: agent:claude-opus-5-5
---
## Statement
For now, agents reach khora through the CLI. They are hosted internally only and cannot reach external cores.

## Rationale
Not reaching external cores is wanted for now, not only accepted.