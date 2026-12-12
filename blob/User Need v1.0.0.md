---
identity__uuid: d271f3cf-4889-4c72-884c-9f12e69966be
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - User Need
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
Who needs something from khora, and what for. Named as the need in the user's terms (e.g. `See why an entity has the shape it has`). User Needs are intended only.
"""

[Metadata.Relationships]
supported_by = { type="list<connection>", description="Features that meet this need.", optional=true }

[Presentation]
badge = "♡ User Need"
accent = "#1c7ed6"
```