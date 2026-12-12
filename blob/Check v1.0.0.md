---
identity__uuid: 81b5d0a8-ed15-4d39-a84b-417dc7ad1c38
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Check
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
What shows that a Feature works: a test, a suite, or a manual check. Named by what it checks. An intended Check is what should prove the Feature; an observed one is a test in the code, with its `file_path`.
"""

[Metadata.Relationships]
validates = { type="list<connection>", description="Features this check proves.", optional=true }

[Data]
Procedure = { type="text", description="How the check is run and what result counts as a pass.", optional=true }

[Presentation]
badge = "✓ Check"
accent = "#d6336c"
```