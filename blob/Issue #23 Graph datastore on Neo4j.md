---
identity__uuid: a377a333-f696-45b2-8ab9-5d6b21dc04ee
identity__type: particular
identity__created_at: 2026-11-25
identity__tags: []
relationships__is_a:
  - "[[Process Instance v1.0.0]]"
  - "[[Issue Loop v1.0.0]]"
relationships__in_process:
  - "[[Milestone Stage 1 kernel core]]"
relationships__in_context_of:
  - "[[Surfaces]]"
  - "[[Surface logic]]"
properties__status: closed
properties__started_at: 2026-11-25
properties__current_phase: Process(v)
properties__ended_at: 2026-11-30
properties__issue: 23
properties__author: agent:claude-opus-5-5
properties__pull_requests:
  - "40"
---
Issue #23 (plan task K6) of [[Milestone Stage 1 kernel core]]: the graph datastore, materialized from the events of the log, on Neo4j. It answers K8's `Query` ([[Stage 1's tasks and gate are stated in events]], item 2). Run by an agent in one go, on Simeon Petkov's request, built on the Issue #25 branch (pull request #39). Reopened on 2026-11-26 in review: the first version stored events and statements, and Simeon Petkov decided that the datastore keeps entities ([[The graph datastore materializes entities, not events]]). Reopened again on 2026-11-30 for the review of pull request #40: literals as value nodes, answers in Cypher, and the review's fixes.

The issue speaks of effects; the event kernel keeps none (`Effects are not a notion of their own`). Here "materialized from effects" reads as: materialized from the statements of accepted events.

## Loop Config

- **Domain:** Complicated. The contract fixes the results (ADR-0XY decision 10: materializing changes speed, never results); the work is the graph's shape, reads at any frontier, and snapshots.
- **Scope of Authority:** a new `datastore-neo4j` module under `src/`, `settings.gradle.kts`, `gradle/libs.versions.toml`, `docker-compose.yml`, `src/README.md`, and this run's entities in `blob/`. Nothing in `docs/` or `events`. In `query`: `DatastoreContract`, the string order of `Values` and a note on `EventsDatastore`.
- **Reservoir capacity:** one pull request.

## Vector

- **Attractor:** a `Datastore` on Neo4j that takes in the log's events, keeps the entities, attributes and relationships they assert as they stand now, answers every query at that frontier, passes `DatastoreContract`, and rebuilds from a snapshot to the same state as from the start of the log.
- **Repulsor:** planning across datastores (P2); joins, paths and `Propagate` (stage 2); past and branch reads, reads by recorded or occurred time and waiting reads (*Not staged*); storing events or statements; giving attributes meaning; changes to `events`; the conflict check (K9); the generic entity view (B2); authentication to Neo4j beyond a user and password.

## Design

From [[The graph datastore materializes entities, not events]]; the rest are the agent's calls, for review in the pull request.

- **Entities.** Each thing is a `Thing` node, its identity as `id`. A thing brought into being by `(,,)` is also an `Entity`. A thing that is only named or referred to stays a plain `Thing`.
- **Statements.** Each statement `(thing, attribute, value)` is a relationship from the thing, typed by the attribute's identity as it is, holding the statement's identity. It ends at the thing a reference names, or at a `Value` node holding the literal's kind and value. The same statement asserted twice is two relationships, and one attribute can hold integers and strings.
- **Retraction.** It deletes what its target asserted, read from the target's event: the `Entity` label, or the relationship with the target's identity and its value node. The thing's other statements stay, as `Statements.at` keeps them. A retraction is a statement too, so a scan of `khora/basic/retracted` finds it; retracting it deletes that statement and does not restore its target. A tuple that a retraction in the same event targets is not written.
- **Frontier.** A `Progress` node holds the last position taken in and the heads of everything taken in with their positions, written in the same transaction as the page. Answers are at that frontier; a query at any other is refused. `DatastoreContract` says which of its tests need past reads.
- **History.** `catchUp`, `follow` and `rebuild` check that each head is in the log at its position, so they refuse another log, or the same events in another order. Following, each new event is a signal to catch up, so an event that failed to be taken in is taken in with the next.
- **Consistency.** This instance's answers and snapshots wait for its writes, so none sees a page half taken in. Missing progress beside existing things, a clear cut short, is refused until the datastore is cleared again.
- **Answers.** Each query is one Cypher query (`CypherQuery`): an operator is a subquery returning its columns, each value a pair of kind and value that compares and sorts as `Values.ORDER`. A sum is added with `+`, which refuses an overflow where `sum` would turn it into a float. Strings now order by code point in `Values`, as Neo4j orders them. Attribute identities and values reach Cypher as parameters.
- **Snapshots.** A snapshot is the datastore's content at a position, as JSON lines: each thing, then each statement with its value. `rebuild(snapshot, log)` restores it and catches up; it refuses a snapshot whose heads are not in the log at their positions.

## Plan

1. Module `datastore-neo4j` (`khora.query.neo4j`), driver 6.3.0, Neo4j 2026.10.2 community in Testcontainers and `docker-compose.yml`.
2. `Neo4jDatastore`: schema, `catchUp`, `follow`, `answer` through `Evaluator`.
3. `Neo4jDatastoreTest` extends `DatastoreContract`; `Neo4jSnapshotDatastoreTest` extends it over a datastore rebuilt from a snapshot.
4. `Snapshot`: write, read, restore, rebuild; a test that a rebuild from a snapshot equals a rebuild from the start of the log.
5. An equivalence test against `EventsDatastore` on generated logs with branches and retractions.
6. `src/README.md` names the module.
7. Reopened: entities instead of events and statements; `DatastoreContract.answersPastFrontiers`; `GraphShapeTest` for what is kept.
8. Reopened for the review of #40: value nodes, `CypherQuery`, the history and consistency checks, contract tests for each finding, `EventsDatastore` marked for tests only.

## Observe

- **Done:** `Neo4jDatastore` passes `DatastoreContract` built from the start of the log, and again rebuilt from a snapshot and caught up (the issue's first box). A rebuild from a snapshot at position 120 of 300 events gives the same snapshot, the same counts of nodes and relationships, and the same answers as a rebuild from the start (the second box). On three generated logs with branches, retractions, repeated statements and mixed kinds of value, nineteen queries give the answers of `EventsDatastore` at four points of the log. `GraphShapeTest` pins what is kept.
- **Not done:** past and branch reads; the conflict check through the graph (K9); moving `EventsDatastore` to the test fixtures.
- **Checked:** `./gradlew build --rerun-tasks` on Java 25: 78 tests in `events`, 26 in `surfaces`, 32 in `log-nats` (against NATS in Docker), 48 in `query` (one skipped: it is for datastores without past reads) and 87 in `datastore-neo4j` (four skipped: they need past reads; against Neo4j 2026.10.2 community in Docker) pass, with no compiler warnings. khora-validate passes on the run, its Decision, its Letters and its Digest. Nothing in `docs/` or `events` changed.
- **Review:** Copilot's review of #40 found ten defects, all fixed, each with a test. Three came from literals as properties: one value per thing and attribute, a retraction removing a value another statement still asserts, and a mix of integer and string stopping the datastore for good. One came from not keeping retractions as statements. The rest came from trusting the stored position, a follower that never retries, a snapshot check on its last event only, a missing progress read as empty, and reads racing writes.
- **Flagged:** [[Restoring a graph snapshot is not one transaction]] (change-later), [[Whoever can write to the Neo4j database changes every answer]] (security), [[A missed event waits for the next while following]] (change-later). Resolved: [[The graph datastore pushes nothing down into Cypher]], [[A thing's values of one attribute are a set of one type]].