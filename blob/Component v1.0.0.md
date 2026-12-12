---
identity__uuid: 7dea8ffd-8584-4461-8715-6fe1421f9fe2
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Component
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
The C4 component level: a part inside a [[Container v1.0.0]] with a responsibility of its own, such as a module or package worth explaining. Named by the part. This level is not modelled for now; a Component exists only where a Decision already names a part inside a Container. An intended Component is a part the design calls for; an observed one is a part the code has, with its `file_path`.
"""

[Metadata.Relationships]
decomposes_into = { type="list<connection>", description="Smaller Components this one is made of.", optional=true }

[Data]
Responsibility = { type="text", description="What this part owns, and what it leaves to other parts.", optional=true }
Interface = { type="text", description="What it takes in, what it gives out, and what it calls.", optional=true }

[Presentation]
badge = "‹› Component"
accent = "#9c36b5"
```