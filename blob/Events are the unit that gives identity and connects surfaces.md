---
identity__uuid: c2a0e761-65ee-4adc-85cf-c9a33342d35e
identity__type: particular
identity__created_at: 2026-11-21
identity__tags: []
relationships__is_a:
  - "[[Decision v1.0.0]]"
relationships__in_context_of:
  - "[[Design]]"
relationships__originates_in:
  - "[[Issue #21 Surface contract types]]"
relationships__decided_by:
  - "[[Simeon Petkov]]"
relationships__answers:
  - "[[Which parts of an entity are reified and keep identity]]"
properties__decided_on: 2026-11-21
properties__status: "active"
properties__kind: "design"
properties__quote: "data is fluid and it can be identified by the traces it leaves - events. Events are the basic unit that acts as the glue between different surfaces."
properties__author: agent:claude-opus-5-5
---
## Statement

Data is identified by the events it leaves. Events are the basic unit of khora and the glue between surfaces:

- **Identity.** Creating an entity, adding an attribute or a relationship, and assigning a behavior are all events, and each event has identity. Anything can be reified by referring to the events that made it.
- **Lasting things.** The identity of something that lasts, such as an entity or a relationship, is the identity of the event that created it. Later events refer back to it. An entity is its creation event and the events that refer to it.
- **Virtual entities.** A thing identified by a pattern of events exists only in the surfaces that read it. It is stored only when an event refers to it, and keeps the same identity when it is.
- **Coherence.** Surfaces are connected by event streams. Each surface reads at a frontier: the set of events it has taken in, closed under their causes. A surface advances only to frontiers its inputs have reached.
- **Vocabularies.** Surfaces may define and use their own events. They translate them into the basic events that origins store. The surface's own event is recorded, and the basic events are caused by it, so its meaning is kept.
- **Translating up.** Reading basic or external events as a surface's events is inference. It may answer "unknown", or give a confidence, but never invents intent.
- **The fixed core.** The basic event vocabulary and the validity of an event (its causes present, its authority checked) are the one fixed part. Everything else is open.

## Rationale

This answers how everything can be reified sustainably: nothing has to be chosen for identity up front, because everything that happened already has it, and nothing is stored in more shapes than someone uses.

The design follows working practice:
- Datomic records each fact with the transaction that asserted it, and transactions can be annotated.
- Automerge and other CRDTs give every operation an id and identify an object by the operation that created it.
- Differential Dataflow, DBSP and Materialize keep connected views consistent by streams of changes plus frontiers, their progress markers.
- Ink & Switch's Cambria translates changes between schemas with bidirectional lenses.

The new part is many event vocabularies kept in step by translation, where most systems pick one.

Costs:
- Translations between vocabularies, and between vocabulary versions, accumulate and have to be maintained, because events are kept forever.
- Overlapping vocabularies of different surfaces need aligning, which is ontology alignment.
- External origins emit differences, not intentions, so their events translate up with uncertainty.
- Fan-out across many surfaces needs streams filtered by scope at the source. Reactive surfaces can loop, and deep stacks add latency.
- Whether every read is a first-class event is not decided here; recording all reads can swamp the log.

Decided without a test scenario: the team chose to go with the design directly.