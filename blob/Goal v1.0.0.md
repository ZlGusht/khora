---
identity__uuid: 20f1625a-65f7-47df-8d99-6bb735753943
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Goal
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
What khora is for: an outcome the system exists to bring about. Named by the outcome as a short statement. Goals are intended only; code has no goals of its own.
"""

[Metadata.Relationships]
motivates = { type="list<connection>", description="User Needs this goal gives rise to.", optional=true }

[Presentation]
badge = "◎ Goal"
accent = "#e8590c"
```