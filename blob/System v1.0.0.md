---
identity__uuid: ad2765de-268c-41f1-b9e0-980a45fcb973
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - System
relationships__is_a:
  - "[[Waypoint v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
A whole system, the top level of the C4 model: khora itself, a system built on khora as content, or an external system it works with. It is the hub of its model: the system's Goals, User Needs, Features, Containers, Checks, Risks, Decisions, Questions and Tours are in_context_of it, and its Tours are the ways to read it. Named by the system, in a few words.

A System is made of [[Container v1.0.0]]s (`decomposes_into`). In khora, containers are surfaces, and the engine. A system built on khora is content, a model and the logic on it: its containers are the surfaces it adds to a khora, and what it needs from khora itself is stated with `uses`, pointing at khora's Features. An external system is not modelled from the inside: it carries `external: true`, a Description, and an Interface.
"""

[Metadata.Relationships]
decomposes_into = { type="list<connection>", description="The Containers the system is made of.", optional=true }
uses = { type="list<connection>", description="What the system depends on: other Systems, or Features of other systems, above all khora's.", optional=true }

[Metadata.Properties]
external = { type="checkbox", description="true = outside what is modelled: only its interface matters here.", optional=true }

[Data]
Responsibility = { type="text", description="What the system owns, and what it leaves to other systems.", optional=true }
Interface = { type="text", description="What it takes in, what it gives out, and what it calls.", optional=true }

[Presentation]
badge = "▣ System"
accent = "#1971c2"
size = [440, 260]
```