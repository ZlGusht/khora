---
identity__uuid: 4590e8fd-160a-4a5b-80d5-e64874f2263d
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Risk
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
Something that could make a Feature or a design Decision fail. Named by what could go wrong. Risks are intended only.
"""

[Metadata.Relationships]
threatens = { type="list<connection>", description="Features or Decisions it could make fail.", optional=true }

[Presentation]
badge = "⚠ Risk"
accent = "#e03131"
```