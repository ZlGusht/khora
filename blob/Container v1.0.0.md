---
identity__uuid: 9d2b0fe9-7ce7-43e2-9273-3e0450cbe1af
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Container
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
The C4 container level: a separately running or stored part of a [[System v1.0.0]], such as an application, a data store or a service. In khora a container is a surface (a datastore, a scope, the event log), or the engine itself. For a system built on khora, its containers are the surfaces it adds to a khora. Named by the part, in a few words.

How containers depend on each other is `uses`; what flows between them goes in their Interface.
"""

[Metadata.Relationships]
uses = { type="list<connection>", description="Containers or Systems this one calls, sends to or reads from.", optional=true }
decomposes_into = { type="list<connection>", description="Components inside it. The component level is not modelled for now.", optional=true }

[Data]
Responsibility = { type="text", description="What this container owns, and what it leaves to other containers.", optional=true }
Interface = { type="text", description="What it takes in, what it gives out, and what it calls.", optional=true }

[Presentation]
badge = "▤ Container"
accent = "#0c8599"
```