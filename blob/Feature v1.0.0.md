---
identity__uuid: 4bfc34e8-ceaf-4d75-b6d4-76cf02cb3038
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Feature
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
Something a user can do with khora. Named by what it lets them do. A Feature can contain smaller Features. An observed Feature is one the code offers, found by an agent reading src/.
"""

[Metadata.Relationships]
contains = { type="list<connection>", description="Smaller Features this one is made of.", optional=true }
implemented_by = { type="list<connection>", description="Containers that provide it.", optional=true }

[Data]
Acceptance = { type="text", description="What must be true when the feature works: the conditions an implementer builds to and a reviewer checks.", optional=true }

[Presentation]
badge = "✦ Feature"
accent = "#2f9e44"
```