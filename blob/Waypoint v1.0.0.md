---
identity__uuid: c2fd28ea-f02f-4315-8366-cdd0f8f2552e
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Waypoint
relationships__is_a:
  - "[[BaseEntity v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
One element of a system's model: something a reader can stop at on a [[Tour v1.0.0]]. Any system can be modelled this way: khora itself, and the systems built on khora as content. The kinds are [[Goal v1.0.0]], [[User Need v1.0.0]], [[Feature v1.0.0]], [[System v1.0.0]], [[Container v1.0.0]], [[Component v1.0.0]], [[Check v1.0.0]] and [[Risk v1.0.0]].

Structure follows the C4 model: a System is made of Containers, and a Container of Components. In khora a Container is a surface, or the engine. The Component level is not modelled for now, except where a Decision already names a part inside a Container. Nothing is_a Waypoint directly.

Each modelled system has a [[System v1.0.0]] entity. Every waypoint, Decision, Question and Tour of that system is in_context_of it, so one query returns the system's whole model.

A waypoint is named in a few words, about 18 characters at most, so its name fits one line on a canvas card. The full statement goes in its Description.

The model exists twice, in one vocabulary. The intended model (`model: intended`) is what the system's people mean it to be. The observed model (`model: observed`) is derived from src/ by an agent. An observed waypoint points at the intended waypoint it realises with `corresponds_to`. Comparing the two is a query: intended with nothing corresponding is planned but not built; observed without `corresponds_to` is built but not planned.

Decisions of kind design play the part of ADRs, and Questions play the part of open questions. A tour may stop at them, and at any other entity.

The Cognitive Tours site is a view of this model. The relationship keys of the waypoint kinds are its edge labels.
"""

[Metadata.Relationships]
corresponds_to = { type="connection", description="On an observed waypoint: the intended waypoint of the same kind it realises. Never set on an intended waypoint.", optional=true }

[Metadata.Properties]
model = { type="text", description="intended = the team's model of the system; observed = derived from src/ by an agent.", values=["intended", "observed"] }
status = { type="text", description="deprecated = kept for history; no longer part of the system or the plan.", values=["active", "deprecated"] }
file_path = { type="text", description="Repository-relative path of the file it lives in. Observed waypoints only.", optional=true }

[Data]
Description = { type="text", description="What it is, in a few sentences, true whatever tour it is read in." }

[Presentation]
size = [400, 240]
expose = ["properties__model", "properties__status"]
rules = [ { when = "properties__status == deprecated", class = "deprecated" } ]
zoom = { far = "title", mid = "card" }
```