---
identity__uuid: 8c5a555c-1e59-4f3f-8e08-1385523b5977
identity__type: particular
identity__created_at: 2026-11-30
identity__tags: []
relationships__is_a:
  - "[[Letter v1.0.0]]"
relationships__in_context_of:
  - "[[Issue #23 Graph datastore on Neo4j]]"
properties__type: change-later
properties__priority: 3
properties__resolved: false
properties__author: agent:claude-opus-5-5
---
## Context

Flagged in the Observe of [[Issue #23 Graph datastore on Neo4j]], from the fix of a review finding on pull request #40.

## Content

While following, each new event is a signal for `Neo4jDatastore` to catch up from its own position. An event that failed to be taken in, because Neo4j was down, is taken in when the next event arrives. If none arrives, the datastore stays one event behind and its answers say so by their frontier.

When: a datastore must be current without new events, or answers wait for a frontier. A retry on a timer, or a catch-up when a read finds the log ahead, would close the gap.