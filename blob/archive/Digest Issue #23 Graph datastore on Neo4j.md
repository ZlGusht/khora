---
identity__uuid: 4b32d090-e3cd-4dbd-bf3d-7622f405741e
identity__type: particular
identity__created_at: 2026-11-25
identity__tags: []
relationships__is_a:
  - "[[Digest v1.0.0]]"
relationships__digest_of:
  - "[[Issue #23 Graph datastore on Neo4j]]"
relationships__in_context_of:
  - "[[Milestone Stage 1 kernel core]]"
properties__type: "digest"
properties__priority: 2
properties__resolved: false
properties__author: agent:claude-opus-5-5
---
## Outcome

The graph datastore exists: `Neo4jDatastore`, in the new `datastore-neo4j` module. It takes in a log's events and keeps what they assert as it stands now: an entity is a node, and each statement is a relationship to the thing it names or to a value node ([[The graph datastore materializes entities, not events]]). A retraction deletes what its target asserted. It answers every query at everything it has taken in, as one Cypher query, with the answers of `EventsDatastore`, and passes `DatastoreContract` both built from the start of the log and rebuilt from a snapshot. A rebuild from a snapshot equals a rebuild from the start of the log. 271 tests pass on Java 25, with NATS and Neo4j in Docker.

Not done: past and branch reads, the conflict check (K9), and moving `EventsDatastore` to the test fixtures.

## Findings

- The first version stored events and statements as nodes, to answer at any frontier. In review, Simeon Petkov decided the datastore keeps entities and answers only now; the log keeps the history.
- The second version kept literals as properties. A property forgets which statement asserted a value, which broke repeated statements, retraction and mixed kinds of value. A node per value fixed all three, and made Cypher patterns of scans and filters.
- A retraction needs no index in the datastore: its target's identity names the event and the tuple, and the tuple says what to delete.
- Storing heads with their log positions lets a datastore check, in one read per head, that a log is the one it took in.
- Neo4j orders strings by code point and Java by UTF-16 unit; `Values` now orders by code point, so the reference and Neo4j agree.

## Frictions

- The issue, the plan's K6 row and ADR-0XY speak of effects, which the event kernel does not keep.
- The first design came from the contract's past-frontier tests rather than from what a datastore is for; the second kept limits as Letters that the review showed were wrong answers. Each took one more round of review.
- `khora-sync open` refuses to run from a worktree, because the vault points at the main checkout. The run's issue comment was posted by hand, with the same marker.

## Considerations

- Review the graph's shape before stage 2 builds traversals on it: entities as nodes, statements as relationships typed by attribute identities, literals as value nodes.
- Move `EventsDatastore` to the `query` module's test fixtures, and with it `Evaluator` and `Graph`, which nothing else uses now.
- [[EventsDatastore works every answer out from all events]] can be resolved: the graph datastore answers from materialized state, and `EventsDatastore` stays as the reference.
- Unresolved Letters: [[Restoring a graph snapshot is not one transaction]], [[Whoever can write to the Neo4j database changes every answer]], [[A missed event waits for the next while following]].
- Proposed issue: restate #23, the plan's K6 row and ADR-0XY decision 10 in events and in this Decision, with the rest of `Documents lag K1's Decisions` (#36).