---
identity__uuid: 61126a57-a1da-4bb7-adf0-07e7d5c5f0b8
identity__type: universal
identity__created_at: 2026-12-07
identity__tags: []
aliases:
  - Tour
relationships__is_a:
  - "[[BaseEntity v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
An ordered reading path through a system's model, for one kind of reader. Named by what the reader comes to understand (e.g. `How an entity is written`). Any entity may be a stop: Waypoints, Decisions, Questions, processes.

The order lives in `stops`. Each stop has a bridge: one sentence that carries the reader from that stop to the next. Bridges belong to the tour, never to the waypoint, because a waypoint's description must hold in every tour. The bridges and `stops` name the same entities in the same order.
"""

[Metadata.Relationships]
stops = { type="list<connection>", description="The stops, in reading order." }

[Metadata.Properties]
status = { type="text", description="deprecated = kept for history; no longer shown.", values=["active", "deprecated"] }

[Data]
Purpose = { type="text", description="Who the tour is for, and what they understand at the end." }
Bridges = { type="text", description="One line per stop, in stop order: `[[stop]]: the sentence that carries the reader to the next stop`. The last line closes the tour." }
```